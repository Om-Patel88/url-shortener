package com.ompatel.shortener.click;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ClickStatsRepository {

    public record DailyCount(LocalDate date, long clicks) {
    }

    public record NamedCount(String name, long clicks) {
    }

    private final JdbcClient jdbc;

    public ClickStatsRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public long uniqueVisitors(long linkId, LocalDate from) {
        return jdbc.sql("""
                select count(distinct visitor_hash) from clicks
                where link_id = :id and clicked_at >= :start
                """)
                .param("id", linkId)
                .param("start", startOf(from))
                .query(Long.class)
                .single();
    }

    /** One row per UTC day from {@code from} to {@code to}, days without clicks included as 0. */
    public List<DailyCount> daily(long linkId, LocalDate from, LocalDate to) {
        return jdbc.sql("""
                select d::date as day, coalesce(c.clicks, 0) as clicks
                from generate_series(cast(:from as timestamp), cast(:to as timestamp), interval '1 day') as d
                left join (
                    select (clicked_at at time zone 'UTC')::date as day, count(*) as clicks
                    from clicks
                    where link_id = :id and clicked_at >= :start
                    group by 1
                ) c on c.day = d::date
                order by d
                """)
                .param("id", linkId)
                .param("from", from)
                .param("to", to)
                .param("start", startOf(from))
                .query((rs, row) -> new DailyCount(rs.getObject("day", LocalDate.class), rs.getLong("clicks")))
                .list();
    }

    public List<NamedCount> topReferrers(long linkId, LocalDate from, int limit) {
        return jdbc.sql("""
                select coalesce(referrer, 'direct') as name, count(*) as clicks
                from clicks
                where link_id = :id and clicked_at >= :start
                group by 1
                order by clicks desc, name
                limit :limit
                """)
                .param("id", linkId)
                .param("start", startOf(from))
                .param("limit", limit)
                .query(NamedCount.class)
                .list();
    }

    public List<NamedCount> browsers(long linkId, LocalDate from) {
        return countBy("browser", linkId, from);
    }

    public List<NamedCount> devices(long linkId, LocalDate from) {
        return countBy("device", linkId, from);
    }

    // column is one of our own constants, never user input
    private List<NamedCount> countBy(String column, long linkId, LocalDate from) {
        return jdbc.sql("""
                select %s as name, count(*) as clicks
                from clicks
                where link_id = :id and clicked_at >= :start
                group by 1
                order by clicks desc, name
                """.formatted(column))
                .param("id", linkId)
                .param("start", startOf(from))
                .query(NamedCount.class)
                .list();
    }

    private static OffsetDateTime startOf(LocalDate day) {
        return day.atStartOfDay().atOffset(ZoneOffset.UTC);
    }
}
