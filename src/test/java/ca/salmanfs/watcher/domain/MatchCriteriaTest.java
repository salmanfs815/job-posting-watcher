package ca.salmanfs.watcher.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ca.salmanfs.watcher.domain.MatchCriteria.RemoteFilter;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class MatchCriteriaTest {

  private static final MatchCriteria EXAMPLE =
      new MatchCriteria(
          List.of("backend", "integration", "java", "platform"),
          List.of("intern", "staff"),
          false,
          List.of("Vancouver", "Remote - Canada"),
          RemoteFilter.ANY);

  private static Posting posting(
      String title, String description, List<String> locations, RemoteType remote) {
    return TestPostings.posting("1", title)
        .descriptionText(description)
        .locations(locations)
        .remote(remote)
        .build();
  }

  static Stream<Arguments> cases() {
    List<String> vancouver = List.of("Vancouver, BC");
    return Stream.of(
        Arguments.of(
            "include in title",
            EXAMPLE,
            posting("Backend Engineer", "", vancouver, RemoteType.ONSITE),
            true),
        Arguments.of(
            "include in description",
            EXAMPLE,
            posting("Software Engineer", "We use Java.", vancouver, RemoteType.ONSITE),
            true),
        Arguments.of(
            "no include keyword",
            EXAMPLE,
            posting("Account Executive", "Sell things.", vancouver, RemoteType.ONSITE),
            false),
        Arguments.of(
            "whole words only: JavaScript is not java",
            EXAMPLE,
            posting("Frontend Developer", "JavaScript and CSS", vancouver, RemoteType.ONSITE),
            false),
        Arguments.of(
            "exclude in title",
            EXAMPLE,
            posting("Staff Backend Engineer", "", vancouver, RemoteType.ONSITE),
            false),
        Arguments.of(
            "exclude only checks the title",
            EXAMPLE,
            posting(
                "Backend Engineer", "Mentor our staff and interns.", vancouver, RemoteType.ONSITE),
            true),
        Arguments.of(
            "exclude is whole-word: internal is not intern",
            EXAMPLE,
            posting("Internal Platform Engineer", "", vancouver, RemoteType.ONSITE),
            true),
        Arguments.of(
            "location punctuation ignored",
            EXAMPLE,
            posting("Backend Engineer", "", List.of("Remote, Canada"), RemoteType.REMOTE),
            true),
        Arguments.of(
            "wrong location",
            EXAMPLE,
            posting("Backend Engineer", "", List.of("Berlin, Germany"), RemoteType.ONSITE),
            false),
        Arguments.of(
            "any of several locations",
            EXAMPLE,
            posting("Backend Engineer", "", List.of("Berlin", "Vancouver, BC"), RemoteType.ONSITE),
            true),
        Arguments.of(
            "no locations on posting",
            EXAMPLE,
            posting("Backend Engineer", "", List.of(), RemoteType.UNKNOWN),
            false),
        Arguments.of(
            "title only ignores description",
            new MatchCriteria(List.of("java"), List.of(), true, List.of(), RemoteFilter.ANY),
            posting("Software Engineer", "Java", vancouver, RemoteType.ONSITE),
            false),
        Arguments.of(
            "remote filter accepts",
            new MatchCriteria(List.of(), List.of(), false, List.of(), RemoteFilter.REMOTE),
            posting("Anything", "", vancouver, RemoteType.REMOTE),
            true),
        Arguments.of(
            "remote filter rejects",
            new MatchCriteria(List.of(), List.of(), false, List.of(), RemoteFilter.REMOTE),
            posting("Anything", "", vancouver, RemoteType.HYBRID),
            false),
        Arguments.of(
            "hybrid filter",
            new MatchCriteria(List.of(), List.of(), false, List.of(), RemoteFilter.HYBRID),
            posting("Anything", "", vancouver, RemoteType.HYBRID),
            true),
        Arguments.of(
            "onsite filter rejects unknown",
            new MatchCriteria(List.of(), List.of(), false, List.of(), RemoteFilter.ONSITE),
            posting("Anything", "", vancouver, RemoteType.UNKNOWN),
            false),
        Arguments.of(
            "empty criteria match everything",
            MatchCriteria.matchAll(),
            posting("Anything", "", List.of(), RemoteType.UNKNOWN),
            true));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("cases")
  void matches(String name, MatchCriteria criteria, Posting posting, boolean expected) {
    assertThat(criteria.matches(posting)).isEqualTo(expected);
  }

  @Test
  void cleansKeywordLists() {
    MatchCriteria criteria =
        new MatchCriteria(
            java.util.Arrays.asList(" java ", "", null, "java"), null, false, null, null);
    assertThat(criteria.includeKeywords()).containsExactly("java");
    assertThat(criteria.excludeKeywords()).isEmpty();
    assertThat(criteria.remote()).isEqualTo(RemoteFilter.ANY);
  }

  @Test
  void remoteFilterParses() {
    assertThat(RemoteFilter.fromId(null)).isEqualTo(RemoteFilter.ANY);
    assertThat(RemoteFilter.fromId(" Remote ")).isEqualTo(RemoteFilter.REMOTE);
    assertThatThrownBy(() -> RemoteFilter.fromId("sometimes"))
        .hasMessageContaining("Unknown remote filter");
  }
}
