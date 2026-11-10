package ca.salmanfs.watcher.adapters.sources.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ca.salmanfs.watcher.application.port.BoardFetchException;
import com.fasterxml.jackson.core.type.TypeReference;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

class SupportTest {

  @Test
  void htmlTextKeepsStructureAndDropsScripts() {
    assertThat(HtmlText.toText("<h2>Role</h2><p>Line one<br>line two</p><style>p{}</style>"))
        .isEqualTo("Role\n\nLine one\nline two");
    assertThat(HtmlText.toText(null)).isEmpty();
    assertThat(HtmlText.fromEscapedHtml("&lt;p&gt;A &amp;amp; B&lt;/p&gt;")).isEqualTo("A & B");
    assertThat(HtmlText.fromEscapedHtml(" ")).isEmpty();
    assertThat(HtmlText.tidy("a  b\r\n\n\n\nc ")).isEqualTo("a b\n\nc");
    assertThat(HtmlText.tidy(null)).isEmpty();
  }

  @Test
  void boardJsonReportsMalformedBodies() {
    assertThat(BoardJson.parse("[1,2]", new TypeReference<List<Integer>>() {}, "x"))
        .containsExactly(1, 2);
    assertThatThrownBy(
            () -> BoardJson.parse("{not json", new TypeReference<List<Integer>>() {}, "Board x"))
        .isInstanceOf(BoardFetchException.class)
        .hasMessageContaining("Board x returned JSON this client does not understand");
    assertThatThrownBy(
            () -> BoardJson.parse("null", new TypeReference<List<Integer>>() {}, "Board x"))
        .hasMessageContaining("empty JSON document");
  }

  @Test
  void boardJsonParsesTimestampsLeniently() {
    assertThat(BoardJson.timestamp("2026-11-06T15:25:07-05:00"))
        .isEqualTo(Instant.parse("2026-11-06T20:25:07Z"));
    assertThat(BoardJson.timestamp("yesterday")).isNull();
    assertThat(BoardJson.timestamp(null)).isNull();
  }

  @Test
  void retryAfterAcceptsSecondsAndHttpDates() {
    HttpHeaders seconds = new HttpHeaders();
    seconds.set(HttpHeaders.RETRY_AFTER, "7");
    assertThat(BoardHttpClient.parseRetryAfter(seconds)).isEqualTo(Duration.ofSeconds(7));

    HttpHeaders date = new HttpHeaders();
    date.set(
        HttpHeaders.RETRY_AFTER,
        DateTimeFormatter.RFC_1123_DATE_TIME.format(
            Instant.now().plusSeconds(120).atZone(ZoneOffset.UTC)));
    assertThat(BoardHttpClient.parseRetryAfter(date))
        .isBetween(Duration.ofSeconds(100), Duration.ofSeconds(121));

    HttpHeaders past = new HttpHeaders();
    past.set(HttpHeaders.RETRY_AFTER, "Wed, 21 Oct 2015 07:28:00 GMT");
    assertThat(BoardHttpClient.parseRetryAfter(past)).isEqualTo(Duration.ZERO);

    HttpHeaders junk = new HttpHeaders();
    junk.set(HttpHeaders.RETRY_AFTER, "soon");
    assertThat(BoardHttpClient.parseRetryAfter(junk)).isNull();
    assertThat(BoardHttpClient.parseRetryAfter(new HttpHeaders())).isNull();
  }
}
