package ca.salmanfs.watcher.domain;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * A job posting normalized across platforms. Field names match the shared watcher/assistant
 * contract.
 */
public record Posting(
    PostingKey key,
    String company,
    String title,
    List<String> locations,
    RemoteType remote,
    String department,
    String employmentType,
    Compensation compensation,
    String url,
    String applyUrl,
    String descriptionText,
    Instant publishedAt,
    Instant updatedAt,
    ContentHash contentHash) {

  public Posting {
    Objects.requireNonNull(key, "key");
    Objects.requireNonNull(contentHash, "contentHash");
    if (title == null || title.isBlank()) {
      throw new IllegalArgumentException("Posting " + key + " has no title");
    }
    title = title.strip();
    company = company == null || company.isBlank() ? key.token() : company.strip();
    locations = locations == null ? List.of() : List.copyOf(locations);
    remote = remote == null ? RemoteType.UNKNOWN : remote;
    department = blankToNull(department);
    employmentType = blankToNull(employmentType);
    url = blankToNull(url);
    applyUrl = blankToNull(applyUrl);
    descriptionText = descriptionText == null ? "" : descriptionText.strip();
  }

  public static Builder builder(PostingKey key) {
    return new Builder(key);
  }

  public Platform platform() {
    return key.platform();
  }

  public String externalId() {
    return key.externalId();
  }

  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value.strip();
  }

  /** Collects normalized fields and computes the content hash on {@link #build()}. */
  public static final class Builder {
    private final PostingKey key;
    private String company;
    private String title;
    private List<String> locations = List.of();
    private RemoteType remote = RemoteType.UNKNOWN;
    private String department;
    private String employmentType;
    private Compensation compensation;
    private String url;
    private String applyUrl;
    private String descriptionText;
    private Instant publishedAt;
    private Instant updatedAt;

    private Builder(PostingKey key) {
      this.key = Objects.requireNonNull(key, "key");
    }

    public Builder company(String company) {
      this.company = company;
      return this;
    }

    public Builder title(String title) {
      this.title = title;
      return this;
    }

    public Builder locations(List<String> locations) {
      this.locations =
          locations == null
              ? List.of()
              : locations.stream()
                  .filter(location -> location != null && !location.isBlank())
                  .map(String::strip)
                  .distinct()
                  .toList();
      return this;
    }

    public Builder remote(RemoteType remote) {
      this.remote = remote == null ? RemoteType.UNKNOWN : remote;
      return this;
    }

    public Builder department(String department) {
      this.department = department;
      return this;
    }

    public Builder employmentType(String employmentType) {
      this.employmentType = employmentType;
      return this;
    }

    public Builder compensation(Compensation compensation) {
      this.compensation = compensation;
      return this;
    }

    public Builder url(String url) {
      this.url = url;
      return this;
    }

    public Builder applyUrl(String applyUrl) {
      this.applyUrl = applyUrl;
      return this;
    }

    public Builder descriptionText(String descriptionText) {
      this.descriptionText = descriptionText;
      return this;
    }

    public Builder publishedAt(Instant publishedAt) {
      this.publishedAt = publishedAt;
      return this;
    }

    public Builder updatedAt(Instant updatedAt) {
      this.updatedAt = updatedAt;
      return this;
    }

    public Posting build() {
      ContentHash hash =
          ContentHash.of(
              title,
              locations,
              remote,
              department,
              employmentType,
              compensation,
              url,
              applyUrl,
              descriptionText);
      return new Posting(
          key,
          company,
          title,
          locations,
          remote,
          department,
          employmentType,
          compensation,
          url,
          applyUrl,
          descriptionText,
          publishedAt,
          updatedAt,
          hash);
    }
  }
}
