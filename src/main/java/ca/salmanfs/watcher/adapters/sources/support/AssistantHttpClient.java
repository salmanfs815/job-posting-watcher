package ca.salmanfs.watcher.adapters.sources.support;

import ca.salmanfs.watcher.application.port.Clock;
import ca.salmanfs.watcher.application.port.Tracer;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Signed HTTP calls to the assistant's internal API, shared by the watch-target source and the
 * assistant sink. Every request carries the HMAC signature headers and, when a span is open, the
 * W3C {@code traceparent} so the assistant continues the watcher's trace.
 */
public class AssistantHttpClient {

  /** A raw response: status, body text, and the {@code Retry-After} header if sent. */
  public record Response(int status, String body, String retryAfter) {}

  private final RestClient restClient;
  private final HmacSigner signer;
  private final Tracer tracer;
  private final Clock clock;
  private final String userAgent;

  public AssistantHttpClient(
      String baseUrl,
      String hmacSecret,
      Duration connectTimeout,
      Duration readTimeout,
      String userAgent,
      Tracer tracer,
      Clock clock) {
    HttpClient http = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
    JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
    factory.setReadTimeout(readTimeout);
    this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    this.signer = new HmacSigner(hmacSecret);
    this.tracer = tracer;
    this.clock = clock;
    this.userAgent = userAgent;
  }

  public Response get(String path) {
    return exchange("GET", path, null);
  }

  public Response postJson(String path, String jsonBody) {
    return exchange("POST", path, jsonBody.getBytes(StandardCharsets.UTF_8));
  }

  private Response exchange(String method, String path, byte[] body) {
    HmacSigner.Signed signed = signer.sign(method, path, body, clock.now());
    RestClient.RequestBodySpec spec =
        restClient
            .method(org.springframework.http.HttpMethod.valueOf(method))
            .uri(path)
            .header(HttpHeaders.USER_AGENT, userAgent)
            .header("X-Watcher-Timestamp", signed.timestamp())
            .header("X-Watcher-Signature", signed.signature())
            .accept(MediaType.APPLICATION_JSON);
    String traceparent = tracer.currentTraceparent();
    if (traceparent != null) {
      spec = spec.header("traceparent", traceparent);
    }
    if (body != null) {
      spec = spec.contentType(MediaType.APPLICATION_JSON).body(body);
    }
    // exchange() (not retrieve()) so 4xx/5xx come back as data for the caller to classify;
    // connection failures still throw ResourceAccessException.
    return spec.exchange(
        (request, response) ->
            new Response(
                response.getStatusCode().value(),
                new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8),
                response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)),
        false);
  }
}
