# snip

A URL shortener with click analytics. Paste a long link, get a 7 character one back, and see how many people clicked it, when, from where and on what kind of device.

I built it to work through the backend problems that hide behind a simple looking product: generating short codes without collisions, keeping the redirect fast, counting clicks without slowing that redirect down, and not letting one client hammer the API.

Java 21, Spring Boot 4, PostgreSQL. The frontend is plain HTML, CSS and JavaScript with no build step.

![Stats page](docs/stats.jpg)

## Features

- Short links with generated codes or a custom alias
- Optional expiry (expired links answer `410 Gone` and are cleaned up later)
- Click stats per link: total clicks, unique visitors, clicks per day, top referrers, browsers and devices
- No accounts. Creating a link returns a manage token, which is the only way to delete it. The frontend keeps it in `localStorage`
- Per-IP rate limiting on the API
- In-memory cache in front of the database for redirects
- 122 tests, the integration ones run against a real Postgres

## Running it

You need JDK 21 and nothing else. The Maven wrapper downloads Maven on first use, and the local run starts its own throwaway Postgres, so there is no database to install.

```bash
./mvnw spring-boot:test-run
```

Then open http://localhost:8080. On Windows use `mvnw.cmd` instead of `./mvnw`. Data is gone when you stop it.

With Docker, this starts the app together with a persistent Postgres:

```bash
docker compose up --build
```

Tests:

```bash
./mvnw test
```

## API

| Method | Path | What it does |
| --- | --- | --- |
| `POST` | `/api/links` | Create a link. Body: `url`, optional `alias`, optional `expiresInDays` (1 to 365) |
| `GET` | `/api/links/{code}` | Link details and total clicks |
| `GET` | `/api/links/{code}/stats?days=30` | Stats for the last 1 to 90 days |
| `DELETE` | `/api/links/{code}` | Delete a link, needs the `X-Manage-Token` header |
| `GET` | `/{code}` | Redirect to the target |

```bash
curl -X POST localhost:8080/api/links \
  -H "Content-Type: application/json" \
  -d '{"url": "https://github.com/Om-Patel88", "alias": "gh-om", "expiresInDays": 30}'
```

```json
{
  "code": "gh-om",
  "shortUrl": "http://localhost:8080/gh-om",
  "targetUrl": "https://github.com/Om-Patel88",
  "createdAt": "2026-11-16T02:35:17.007Z",
  "expiresAt": "2026-12-16T02:35:17.007Z",
  "manageToken": "2472defe..."
}
```

Errors come back as `{"error": "alias_taken", "message": "That alias is already taken"}` with a matching status code (400, 403, 404, 409 or 429).

## How it works

```
                 +--------------------+
  GET /{code} -> | RedirectController | -> 302
                 +--------------------+
                    |              |
              cache lookup     queue click (never blocks)
                    |              |
               +---------+   +---------------+   batch insert, every 1s
               | Caffeine|   | ClickRecorder | ------------------+
               +---------+   +---------------+                   |
                    | miss                                       v
                    +-------------------------------------> PostgreSQL
                                                                 ^
  /api/** -> rate limiter -> LinkController -> LinkService ------+
```

### Short codes

The usual options are random codes (need a retry loop on collisions, and collisions get more likely as the table fills) or encoding an auto-increment id in base62 (no collisions, but codes are sequential, so anyone can walk through every link).

I take the next value from a Postgres sequence and multiply it by a constant modulo 62^7 before encoding it in base62. As long as the constant shares no factor with 62^7 (so it is odd and not a multiple of 31), that multiplication is a bijection on `[0, 62^7)`. Two ids can never produce the same code, and consecutive ids land far apart: ids 1, 2 and 3 become `cJh4K7r`, `EdO8eFi` and `qx5CyNZ`. That gives about 3.5 trillion codes with no retry loop. The code is in [CodeGenerator.java](src/main/java/com/ompatel/shortener/link/CodeGenerator.java), and a test checks the first 100,000 ids for duplicates and that decoding reverses encoding.

This is obfuscation, not security. Someone who knows the multiplier can enumerate codes, so short links should be treated as public either way.

Custom aliases live in the same column as generated codes. The unique constraint settles races (the loser gets a `409`), and if a generated code happens to equal an existing alias the service just moves on to the next sequence value.

### Redirects

`GET /{code}` is the hot path, so it does as little as possible. Lookups go through a Caffeine cache (10,000 entries, 10 minute TTL). Misses are cached too, for 30 seconds, so someone scanning random codes does not turn every request into a database query. Deleting a link evicts it right away.

The redirect is a `302` with `Cache-Control: no-store` and not a `301`. A `301` would be cached by browsers, which is nicer for latency but means repeat clicks never reach the server and the stats would be wrong.

### Click analytics

Writing a row per click inside the redirect would tie redirect latency to the database. Instead the handler puts the click on a bounded in-memory queue and returns. A scheduled task drains the queue every second and writes up to 500 clicks per JDBC batch.

If the queue is full (database down, or a burst bigger than it can absorb) new clicks are dropped and counted instead of blocking redirects. I decided that losing some analytics is better than slow or failing redirects. The other cost is durability: clicks that are still in the queue are lost if the process is killed. For exact counts the queue would have to be something durable like Kafka or a Redis stream.

Per click it stores the time, the referrer host, a browser and device guess from the user agent, and a visitor hash. The hash is the first 16 hex characters of `sha256(salt + ip + user agent)`, which is enough to count unique visitors without keeping IP addresses.

The stats queries aggregate straight from the `clicks` table using an index on `(link_id, clicked_at)`, and `generate_series` fills in the days with no clicks. That is fine at this scale. With a lot more traffic I would roll clicks up into a per-day table and query that.

### Rate limiting

A token bucket per client IP: 10 link creations per minute, and 120 requests per minute for the rest of the API. Token buckets allow a short burst but hold the average rate, which fits a form people use a few times in a row. Redirects are not limited. Buckets are kept in a Caffeine cache that drops idle ones, so memory stays bounded. Over the limit you get a `429` with a `Retry-After` header.

### URL validation

Only `http` and `https`, at most 2048 characters. Links back to the shortener itself are rejected (redirect loops), and so are `localhost` and private or loopback IP addresses, including the decimal and hex spellings browsers accept. The service never fetches the target, so there is no SSRF risk here; the checks are only there to refuse links that cannot be useful to anyone else.

### Database

Two tables, created by a Flyway migration: [V1__create_links_and_clicks.sql](src/main/resources/db/migration/V1__create_links_and_clicks.sql). SQL is written by hand with Spring's `JdbcClient` and there is no ORM, because with two tables and a handful of aggregate queries I wanted to see exactly what runs. Only the SHA-256 of the manage token is stored.

## Limitations

- The cache, the rate limiter and the click queue all live inside one process. Running several instances would need a shared store such as Redis for rate limits, and a deleted link could keep redirecting on other instances until their cache entry expires (up to 10 minutes).
- Clicks still in the queue are lost on a crash, as described above.
- Unique visitors are approximate. People behind the same NAT with the same browser count as one, and one person on two networks counts as two.
- Browser and device detection is a small hand-written classifier and will get unusual user agents wrong.
- No accounts, so losing the manage token means the link cannot be deleted before it expires.
- No abuse protection beyond rate limiting. A public instance would need a blocklist or a safe browsing check for malicious targets.

## Tests

```bash
./mvnw test
```

Unit tests cover the code generator, the token bucket (with a fake clock), the user agent classifier and URL validation. Integration tests start the whole app with MockMvc against an embedded PostgreSQL (a real Postgres process, started by the test run) and cover the full flow: create, redirect, flush, stats, expiry, deletion, alias conflicts, rate limits and 50 concurrent creates. I picked embedded Postgres over H2 because the stats queries use Postgres features and I wanted tests to hit the same engine as production.

## Deploying

`render.yaml` is a Render blueprint for a free web service built from the Dockerfile. The database is a free Postgres on [Neon](https://neon.tech), because Render deletes its own free databases after a month.

1. Create a Neon project and copy the connection details.
2. Create the blueprint on Render from this repo. It asks for three values:
   - `DB_URL`: `jdbc:postgresql://<neon-host>/<database>?sslmode=require`
   - `DB_USER` and `DB_PASSWORD`: the Neon role and its password
3. After the first deploy set `APP_BASE_URL` to the public URL of the service, since that is what short links are built from.

Both free tiers go to sleep when idle, so the first request after a quiet period takes a while.

Configuration is through environment variables:

| Variable | Default | Meaning |
| --- | --- | --- |
| `DB_URL` | not set | Full JDBC URL, overrides host, port and name |
| `DB_HOST`, `DB_PORT`, `DB_NAME` | local Postgres | Database location when `DB_URL` is not set |
| `DB_USER`, `DB_PASSWORD` | `shortener` | Database login |
| `APP_BASE_URL` | `http://localhost:8080` | Public URL used in short links |
| `APP_VISITOR_SALT` | dev value | Salt for visitor hashes, set this in production |
| `APP_TRUST_FORWARDED_HEADERS` | `false` | Read the client IP from `X-Forwarded-For` (needed behind a proxy) |
| `APP_CODE_MULTIPLIER` | built in | Multiplier used to scramble ids |

## Project layout

```
src/main/java/com/ompatel/shortener
  link/        code generation, validation, link API, redirects, cache
  click/       click queue, stats queries, user agent and referrer parsing
  ratelimit/   token bucket and the interceptor that applies it
  web/         error handling, client IP
  config/      typed configuration
src/main/resources
  db/migration schema
  static/      frontend
```
