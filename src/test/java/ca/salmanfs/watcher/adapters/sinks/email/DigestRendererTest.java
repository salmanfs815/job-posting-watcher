package ca.salmanfs.watcher.adapters.sinks.email;

import static org.assertj.core.api.Assertions.assertThat;

import ca.salmanfs.watcher.domain.CompanyBoard;
import ca.salmanfs.watcher.domain.Compensation;
import ca.salmanfs.watcher.domain.Platform;
import ca.salmanfs.watcher.domain.Posting;
import ca.salmanfs.watcher.domain.RemoteType;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class DigestRendererTest {

  private static Posting posting(String company, String id, String title) {
    return Posting.builder(CompanyBoard.of(Platform.ASHBY, company.toLowerCase()).keyFor(id))
        .company(company)
        .title(title)
        .locations(List.of("Vancouver, BC"))
        .remote(RemoteType.HYBRID)
        .department("Engineering")
        .employmentType("FullTime")
        .compensation(
            new Compensation(new BigDecimal("140000"), new BigDecimal("170000"), "CAD", "year"))
        .url("https://jobs.example.com/" + id)
        .build();
  }

  @Test
  void groupsByCompanyAndRendersBothParts() {
    List<Posting> postings =
        List.of(
            posting("Zeta", "1", "Platform Engineer"),
            posting("Acme", "2", "Backend Engineer <script>"),
            posting("Acme", "3", "API Engineer"));

    DigestRenderer.Rendered digest = new DigestRenderer().render(postings, "[Job Watcher]");

    assertThat(digest.subject()).isEqualTo("[Job Watcher] 3 new postings at 2 companies");
    assertThat(digest.html())
        .contains("href=\"https://jobs.example.com/2\"")
        .contains("Backend Engineer &lt;script&gt;")
        .doesNotContain("Backend Engineer <script>")
        .contains("Vancouver, BC · Hybrid · Engineering · FullTime · 140,000–170,000 CAD per year");
    assertThat(digest.html().indexOf("Acme")).isLessThan(digest.html().indexOf("Zeta"));
    assertThat(digest.html().indexOf("API Engineer"))
        .isLessThan(digest.html().indexOf("Backend Engineer"));

    assertThat(digest.text())
        .startsWith("3 new postings at 2 companies")
        .contains("== Acme (2) ==")
        .contains("* API Engineer\n  Vancouver, BC")
        .contains("  https://jobs.example.com/3");
  }

  @Test
  void singularSubjectAndUnsafeLinks() {
    Posting posting =
        Posting.builder(CompanyBoard.of(Platform.ASHBY, "acme").keyFor("1"))
            .company("Acme")
            .title("Engineer")
            .url("javascript:alert(1)")
            .build();

    DigestRenderer.Rendered digest = new DigestRenderer().render(List.of(posting), "");

    assertThat(digest.subject()).isEqualTo("1 new posting at 1 company");
    assertThat(digest.html()).doesNotContain("javascript:");
    assertThat(digest.text()).doesNotContain("javascript:");
  }

  @Test
  void formatsPartialPay() {
    assertThat(DigestRenderer.pay(null)).isNull();
    assertThat(DigestRenderer.pay(new Compensation(new BigDecimal("40"), null, "USD", "hour")))
        .isEqualTo("from 40 USD per hour");
    assertThat(DigestRenderer.pay(new Compensation(null, new BigDecimal("90000"), null, null)))
        .isEqualTo("up to 90,000");
    assertThat(
            DigestRenderer.pay(
                new Compensation(new BigDecimal("47"), new BigDecimal("47"), "USD", "hour")))
        .isEqualTo("47 USD per hour");
  }
}
