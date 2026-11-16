package com.ompatel.shortener.link;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class LinkRepository {

    private final JdbcClient jdbc;

    public LinkRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public long nextId() {
        return jdbc.sql("select nextval('link_id_seq')").query(Long.class).single();
    }

    /** Throws DuplicateKeyException if the code is already taken. */
    public void insert(Link link) {
        jdbc.sql("""
                insert into links (id, code, target_url, custom_alias, manage_token, created_at, expires_at)
                values (:id, :code, :targetUrl, :customAlias, :token, :createdAt, :expiresAt)
                """)
                .param("id", link.id())
                .param("code", link.code())
                .param("targetUrl", link.targetUrl())
                .param("customAlias", link.customAlias())
                .param("token", link.manageTokenHash())
                .param("createdAt", toOffset(link.createdAt()))
                .param("expiresAt", toOffset(link.expiresAt()))
                .update();
    }

    public Optional<Link> findByCode(String code) {
        return jdbc.sql("select * from links where code = :code")
                .param("code", code)
                .query(LinkRepository::mapLink)
                .optional();
    }

    public void deleteById(long id) {
        jdbc.sql("delete from links where id = :id").param("id", id).update();
    }

    public long countClicks(long linkId) {
        return jdbc.sql("select count(*) from clicks where link_id = :id")
                .param("id", linkId)
                .query(Long.class)
                .single();
    }

    /** Clicks cascade with the link. Returns how many links were removed. */
    public int deleteExpiredBefore(Instant cutoff) {
        return jdbc.sql("delete from links where expires_at < :cutoff")
                .param("cutoff", toOffset(cutoff))
                .update();
    }

    private static Link mapLink(ResultSet rs, int row) throws SQLException {
        OffsetDateTime expires = rs.getObject("expires_at", OffsetDateTime.class);
        return new Link(
                rs.getLong("id"),
                rs.getString("code"),
                rs.getString("target_url"),
                rs.getBoolean("custom_alias"),
                rs.getString("manage_token"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                expires == null ? null : expires.toInstant());
    }

    static OffsetDateTime toOffset(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }
}
