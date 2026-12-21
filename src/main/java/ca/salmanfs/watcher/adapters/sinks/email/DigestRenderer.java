package ca.salmanfs.watcher.adapters.sinks.email;

import ca.salmanfs.watcher.domain.Compensation;
import ca.salmanfs.watcher.domain.Posting;
import ca.salmanfs.watcher.domain.RemoteType;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

/** Renders the digest as HTML and as plain text from the templates in {@code templates/email}. */
public final class DigestRenderer {

  /** Both bodies of one digest email. */
  public record Rendered(String subject, String html, String text) {}

  private final TemplateEngine engine;

  public DigestRenderer() {
    this.engine = new TemplateEngine();
    engine.addTemplateResolver(resolver("*.html", TemplateMode.HTML, 1));
    engine.addTemplateResolver(resolver("*.txt", TemplateMode.TEXT, 2));
  }

  public Rendered render(List<Posting> postings, String subjectPrefix) {
    return render(postings, subjectPrefix, 0);
  }

  /**
   * @param heldBack older pending postings suppressed by the digest cap; noted in the digest so the
   *     reader knows the list was trimmed, not exhaustive
   */
  public Rendered render(List<Posting> postings, String subjectPrefix, int heldBack) {
    List<Map<String, Object>> companies = groupByCompany(postings);
    Context context = new Context(Locale.ENGLISH);
    context.setVariable("total", postings.size());
    context.setVariable("companyCount", companies.size());
    context.setVariable("companies", companies);
    context.setVariable("heldBack", heldBack);

    String subject =
        "%s %d new %s at %d %s"
            .formatted(
                subjectPrefix,
                postings.size(),
                postings.size() == 1 ? "posting" : "postings",
                companies.size(),
                companies.size() == 1 ? "company" : "companies")
            .strip();
    return new Rendered(
        subject, engine.process("digest.html", context), engine.process("digest.txt", context));
  }

  /** Companies in alphabetical order, each with its postings ordered by title. */
  private static List<Map<String, Object>> groupByCompany(List<Posting> postings) {
    Map<String, List<Posting>> grouped = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    for (Posting posting : postings) {
      grouped.computeIfAbsent(posting.company(), company -> new ArrayList<>()).add(posting);
    }
    List<Map<String, Object>> companies = new ArrayList<>();
    grouped.forEach((company, items) -> {
      Map<String, Object> group = new LinkedHashMap<>();
      group.put("name", company);
      group.put(
          "postings",
          items.stream()
              .sorted(Comparator.comparing(Posting::title, String.CASE_INSENSITIVE_ORDER))
              .map(DigestRenderer::item)
              .toList());
      companies.add(group);
    });
    return companies;
  }

  private static Map<String, Object> item(Posting posting) {
    Map<String, Object> item = new LinkedHashMap<>();
    item.put("title", posting.title());
    item.put("url", safeUrl(posting.url() != null ? posting.url() : posting.applyUrl()));
    item.put("details", details(posting));
    return item;
  }

  /** One line of facts under the title: locations, workplace, department, type, pay. */
  private static String details(Posting posting) {
    List<String> parts = new ArrayList<>();
    if (!posting.locations().isEmpty()) {
      parts.add(String.join(" / ", posting.locations()));
    }
    if (posting.remote() != RemoteType.UNKNOWN) {
      parts.add(
          switch (posting.remote()) {
            case REMOTE -> "Remote";
            case HYBRID -> "Hybrid";
            default -> "On-site";
          });
    }
    if (posting.department() != null) {
      parts.add(posting.department());
    }
    if (posting.employmentType() != null) {
      parts.add(posting.employmentType());
    }
    String pay = pay(posting.compensation());
    if (pay != null) {
      parts.add(pay);
    }
    return String.join(" · ", parts);
  }

  static String pay(Compensation compensation) {
    if (compensation == null) {
      return null;
    }
    NumberFormat numbers = NumberFormat.getIntegerInstance(Locale.ENGLISH);
    String range;
    if (compensation.min() != null && compensation.max() != null) {
      range =
          compensation.min().compareTo(compensation.max()) == 0
              ? numbers.format(compensation.min())
              : numbers.format(compensation.min()) + "–" + numbers.format(compensation.max());
    } else if (compensation.min() != null) {
      range = "from " + numbers.format(compensation.min());
    } else {
      range = "up to " + numbers.format(compensation.max());
    }
    String currency = compensation.currency() == null ? "" : " " + compensation.currency();
    String interval = compensation.interval() == null ? "" : " per " + compensation.interval();
    return range + currency + interval;
  }

  /** Only web links are rendered as links; anything else from a board response is dropped. */
  private static String safeUrl(String url) {
    if (url == null) {
      return null;
    }
    String lower = url.toLowerCase(Locale.ROOT);
    return Set.of("https://", "http://").stream().anyMatch(lower::startsWith) ? url : null;
  }

  private static ClassLoaderTemplateResolver resolver(
      String pattern, TemplateMode mode, int order) {
    ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
    resolver.setPrefix("templates/email/");
    resolver.setResolvablePatterns(Set.of(pattern));
    resolver.setTemplateMode(mode);
    resolver.setCharacterEncoding("UTF-8");
    resolver.setOrder(order);
    resolver.setCheckExistence(true);
    return resolver;
  }
}
