package com.ompatel.shortener.click;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicLong;

import com.ompatel.shortener.Sha256;
import com.ompatel.shortener.config.AppProperties;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Collects clicks in memory and writes them in batches, so a redirect never
 * waits on the database. If the queue fills up (database down or a traffic
 * spike) new clicks are dropped instead of slowing redirects down.
 */
@Component
public class ClickRecorder {

    private static final Logger log = LoggerFactory.getLogger(ClickRecorder.class);

    // the where exists skips clicks for links deleted after the redirect,
    // otherwise the foreign key would fail the whole batch
    private static final String INSERT = """
            insert into clicks (link_id, clicked_at, referrer, browser, device, visitor_hash)
            select ?, ?, ?, ?, ?, ?
            where exists (select 1 from links where id = ?)
            """;

    public record Click(long linkId, Instant clickedAt, String referrer, String browser,
                        String device, String visitorHash) {
    }

    private final BlockingQueue<Click> queue;
    private final int batchSize;
    private final String salt;
    private final JdbcTemplate jdbc;
    private final AtomicLong dropped = new AtomicLong();
    private long droppedAtLastLog;
    private long lastDropLogMillis;

    public ClickRecorder(JdbcTemplate jdbc, AppProperties props) {
        this.jdbc = jdbc;
        this.queue = new ArrayBlockingQueue<>(props.clicks().queueCapacity());
        this.batchSize = props.clicks().batchSize();
        this.salt = props.visitorSalt();
    }

    public void record(long linkId, String ip, String userAgent, String referer) {
        UserAgentClassifier.Result ua = UserAgentClassifier.classify(userAgent);
        Click click = new Click(linkId, Instant.now(), Referrers.host(referer), ua.browser(), ua.device(),
                visitorHash(ip, userAgent));
        if (!queue.offer(click)) {
            dropped.incrementAndGet();
        }
    }

    /** First 16 hex chars of sha256(salt + ip + ua). The raw IP is never stored. */
    String visitorHash(String ip, String userAgent) {
        return Sha256.hex(salt + ip + (userAgent == null ? "" : userAgent)).substring(0, 16);
    }

    public long droppedCount() {
        return dropped.get();
    }

    @Scheduled(fixedDelayString = "${app.clicks.flush-interval:1s}")
    public synchronized void flush() {
        List<Click> batch = new ArrayList<>(batchSize);
        while (queue.drainTo(batch, batchSize) > 0) {
            write(batch);
            batch.clear();
        }
        logDrops();
    }

    @PreDestroy
    void flushOnShutdown() {
        flush();
    }

    private void write(List<Click> batch) {
        try {
            jdbc.batchUpdate(INSERT, batch, batch.size(), ClickRecorder::bind);
        } catch (DataIntegrityViolationException e) {
            // a link can still get deleted between the exists check and the insert;
            // fall back to one row at a time so one bad click does not lose the rest
            log.info("Batch insert of {} clicks hit a constraint, retrying one by one", batch.size());
            for (Click click : batch) {
                try {
                    jdbc.update(INSERT, ps -> bind(ps, click));
                } catch (DataIntegrityViolationException single) {
                    log.debug("Dropping click for deleted link {}", click.linkId());
                }
            }
        } catch (DataAccessException e) {
            log.error("Could not save {} clicks, dropping them", batch.size(), e);
        }
    }

    private static void bind(PreparedStatement ps, Click c) throws SQLException {
        ps.setLong(1, c.linkId());
        ps.setObject(2, c.clickedAt().atOffset(ZoneOffset.UTC));
        ps.setString(3, c.referrer());
        ps.setString(4, c.browser());
        ps.setString(5, c.device());
        ps.setString(6, c.visitorHash());
        ps.setLong(7, c.linkId());
    }

    private void logDrops() {
        long total = dropped.get();
        long now = System.currentTimeMillis();
        if (total > droppedAtLastLog && now - lastDropLogMillis > 60_000) {
            log.warn("Click queue was full, dropped {} clicks so far ({} since last warning)",
                    total, total - droppedAtLastLog);
            droppedAtLastLog = total;
            lastDropLogMillis = now;
        }
    }
}
