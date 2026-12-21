package ca.salmanfs.watcher.adapters.sinks.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import ca.salmanfs.watcher.adapters.sources.support.AssistantHttpClient;
import ca.salmanfs.watcher.application.port.DeliveryResult;
import ca.salmanfs.watcher.application.port.OutboxEntry;
import ca.salmanfs.watcher.application.port.OutboxEvent;
import ca.salmanfs.watcher.application.port.Tracer;
import ca.salmanfs.watcher.domain.PostingChange;
import ca.salmanfs.watcher.domain.TestPostings;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.ResourceAccessException;
import tools.jackson.databind.json.JsonMapper;

class AssistantSinkTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();

  /** AssistantHttpClient with the transport replaced; signing still runs in the real client. */
  private static AssistantHttpClient fakeClient(
      AssistantHttpClient.Response response, AtomicReference<String> sentBody) {
    return new AssistantHttpClient(
        "http://assistant.test",
        "secret",
        Duration.ofSeconds(1),
        Duration.ofSeconds(1),
        "test",
        Tracer.NOOP,
        Instant::now) {
      @Override
      public Response postJson(String path, String jsonBody) {
        sentBody.set(jsonBody);
        if (response == null) {
          throw new ResourceAccessException("connection refused");
        }
        return response;
      }
    };
  }

  private static OutboxEntry entry(long id) {
    return new OutboxEntry(
        id,
        OutboxEvent.of(
            UUID.randomUUID(),
            "assistant",
            new PostingChange.Created(TestPostings.posting(Long.toString(id))),
            Instant.now()),
        0,
        null,
        Instant.now());
  }

  @Test
  void appliesPerEventResults() {
    OutboxEntry a = entry(1);
    OutboxEntry b = entry(2);
    OutboxEntry c = entry(3);
    String body =
        "{\"results\":["
            + "{\"eventId\":\""
            + a.event().eventId()
            + "\",\"status\":\"applied\",\"error\":null},"
            + "{\"eventId\":\""
            + b.event().eventId()
            + "\",\"status\":\"duplicate\",\"error\":null},"
            + "{\"eventId\":\""
            + c.event().eventId()
            + "\",\"status\":\"rejected\",\"error\":\"bad posting\"}]}";
    AtomicReference<String> sent = new AtomicReference<>();
    AssistantSink sink =
        new AssistantSink(
            fakeClient(new AssistantHttpClient.Response(200, body, null), sent), JSON);

    Map<Long, DeliveryResult> results = sink.deliver(List.of(a, b, c));

    assertThat(results.get(1L)).isInstanceOf(DeliveryResult.Delivered.class);
    assertThat(results.get(2L)).isInstanceOf(DeliveryResult.Delivered.class);
    assertThat(results.get(3L))
        .isInstanceOfSatisfying(
            DeliveryResult.Rejected.class, r -> assertThat(r.error()).contains("bad posting"));
    assertThat(sent.get()).contains("\"events\"", a.event().eventId().toString());
  }

  @Test
  void outageAndServerErrorsStayPendingForRetry() {
    AssistantSink down = new AssistantSink(fakeClient(null, new AtomicReference<>()), JSON);
    assertThat(down.deliver(List.of(entry(1))).values())
        .allMatch(r -> r instanceof DeliveryResult.Retry);

    AssistantSink busy =
        new AssistantSink(
            fakeClient(
                new AssistantHttpClient.Response(503, "down", "120"), new AtomicReference<>()),
            JSON);
    assertThat(busy.deliver(List.of(entry(1))).get(1L))
        .isInstanceOfSatisfying(
            DeliveryResult.Retry.class,
            r -> assertThat(r.retryAfter()).isEqualTo(Duration.ofSeconds(120)));
  }

  @Test
  void unauthorizedIsRetryableSoAFixedSecretStillDelivers() {
    AssistantSink sink =
        new AssistantSink(
            fakeClient(new AssistantHttpClient.Response(401, "{}", null), new AtomicReference<>()),
            JSON);
    assertThat(sink.deliver(List.of(entry(1))).get(1L))
        .isInstanceOfSatisfying(
            DeliveryResult.Retry.class, r -> assertThat(r.error()).contains("HMAC"));
  }

  @Test
  void otherClientErrorsArePermanent() {
    AssistantSink sink =
        new AssistantSink(
            fakeClient(
                new AssistantHttpClient.Response(422, "too many", null), new AtomicReference<>()),
            JSON);
    assertThat(sink.deliver(List.of(entry(1))).get(1L)).isInstanceOf(DeliveryResult.Rejected.class);
  }
}
