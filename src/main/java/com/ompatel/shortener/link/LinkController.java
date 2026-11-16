package com.ompatel.shortener.link;

import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import com.ompatel.shortener.click.ClickStatsRepository;
import com.ompatel.shortener.click.ClickStatsRepository.DailyCount;
import com.ompatel.shortener.click.ClickStatsRepository.NamedCount;
import com.ompatel.shortener.config.AppProperties;
import com.ompatel.shortener.web.ApiException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/links")
public class LinkController {

    public record CreateLinkRequest(String url, String alias, Integer expiresInDays) {
    }

    public record CreatedLinkResponse(String code, String shortUrl, String targetUrl,
                                      Instant createdAt, Instant expiresAt, String manageToken) {
    }

    public record LinkResponse(String code, String shortUrl, String targetUrl,
                               Instant createdAt, Instant expiresAt, long totalClicks) {
    }

    public record StatsResponse(String code, String shortUrl, String targetUrl,
                                Instant createdAt, Instant expiresAt, long totalClicks, long uniqueVisitors,
                                List<DailyCount> daily, List<NamedCount> referrers,
                                List<NamedCount> browsers, List<NamedCount> devices) {
    }

    private final LinkService links;
    private final ClickStatsRepository stats;
    private final String baseUrl;

    public LinkController(LinkService links, ClickStatsRepository stats, AppProperties props) {
        this.links = links;
        this.stats = stats;
        this.baseUrl = props.baseUrl();
    }

    @PostMapping
    ResponseEntity<CreatedLinkResponse> create(@RequestBody CreateLinkRequest request) {
        LinkService.CreatedLink created = links.create(request.url(), request.alias(), request.expiresInDays());
        Link link = created.link();
        var body = new CreatedLinkResponse(link.code(), shortUrl(link), link.targetUrl(),
                link.createdAt(), link.expiresAt(), created.manageToken());
        return ResponseEntity.created(URI.create("/api/links/" + link.code())).body(body);
    }

    @GetMapping("/{code}")
    LinkResponse get(@PathVariable String code) {
        Link link = links.get(code);
        return new LinkResponse(link.code(), shortUrl(link), link.targetUrl(),
                link.createdAt(), link.expiresAt(), links.totalClicks(link));
    }

    @GetMapping("/{code}/stats")
    StatsResponse stats(@PathVariable String code, @RequestParam(defaultValue = "30") int days) {
        if (days < 1 || days > 90) {
            throw ApiException.badRequest("invalid_request", "days must be between 1 and 90");
        }
        Link link = links.get(code);
        // the window is whole UTC days, ending today
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        LocalDate from = today.minusDays(days - 1);
        return new StatsResponse(link.code(), shortUrl(link), link.targetUrl(),
                link.createdAt(), link.expiresAt(),
                links.totalClicks(link),
                stats.uniqueVisitors(link.id(), from),
                stats.daily(link.id(), from, today),
                stats.topReferrers(link.id(), from, 10),
                stats.browsers(link.id(), from),
                stats.devices(link.id(), from));
    }

    @DeleteMapping("/{code}")
    ResponseEntity<Void> delete(@PathVariable String code,
                                @RequestHeader(name = "X-Manage-Token", required = false) String token) {
        links.delete(code, token);
        return ResponseEntity.noContent().build();
    }

    private String shortUrl(Link link) {
        return baseUrl + "/" + link.code();
    }
}
