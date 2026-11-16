package com.ompatel.shortener.link;

import java.time.Duration;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Expired links keep answering 410 for a while so people get a clear message,
 * then they are deleted for good (their clicks go with them).
 */
@Component
public class ExpiredLinkCleanup {

    private static final Logger log = LoggerFactory.getLogger(ExpiredLinkCleanup.class);
    static final Duration GRACE_PERIOD = Duration.ofDays(30);

    private final LinkRepository links;

    public ExpiredLinkCleanup(LinkRepository links) {
        this.links = links;
    }

    @Scheduled(cron = "0 15 4 * * *", zone = "UTC")
    public int deleteOldExpiredLinks() {
        int deleted = links.deleteExpiredBefore(Instant.now().minus(GRACE_PERIOD));
        if (deleted > 0) {
            log.info("Deleted {} links that expired more than {} days ago", deleted, GRACE_PERIOD.toDays());
        }
        return deleted;
    }
}
