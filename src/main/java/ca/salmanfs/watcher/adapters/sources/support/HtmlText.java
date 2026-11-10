package ca.salmanfs.watcher.adapters.sources.support;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.parser.Parser;
import org.jsoup.select.NodeTraversor;
import org.jsoup.select.NodeVisitor;

/**
 * Turns posting HTML into plain text. The HTML is parsed (never executed or regex-stripped), script
 * and style content is dropped, and block structure becomes line breaks.
 */
public final class HtmlText {

  private HtmlText() {}

  /** Converts HTML to text; null or blank input gives an empty string. */
  public static String toText(String html) {
    if (html == null || html.isBlank()) {
      return "";
    }
    Document document = Jsoup.parse(html);
    document.select("script, style, noscript, iframe").remove();
    StringBuilder text = new StringBuilder();
    NodeTraversor.traverse(new TextCollector(text), document.body());
    return tidy(text.toString());
  }

  /** Converts HTML whose markup is itself entity-escaped, as Greenhouse returns it. */
  public static String fromEscapedHtml(String escapedHtml) {
    if (escapedHtml == null || escapedHtml.isBlank()) {
      return "";
    }
    return toText(Parser.unescapeEntities(escapedHtml, false));
  }

  /** Normalizes plain text from an API: unifies whitespace and trims blank runs. */
  public static String tidy(String text) {
    if (text == null) {
      return "";
    }
    return text.replace(' ', ' ')
        .replace("\r", "")
        .replaceAll("[ \\t]+", " ")
        .replaceAll(" ?\\n ?", "\n")
        .replaceAll("\\n{3,}", "\n\n")
        .strip();
  }

  private record TextCollector(StringBuilder text) implements NodeVisitor {

    @Override
    public void head(Node node, int depth) {
      if (node instanceof TextNode textNode) {
        text.append(textNode.text());
      } else if (node instanceof Element element) {
        if (element.normalName().equals("li")) {
          text.append("\n- ");
        } else if (element.normalName().equals("br") || element.isBlock()) {
          text.append('\n');
        }
      }
    }

    @Override
    public void tail(Node node, int depth) {
      // A list item ends where the next one starts, so it adds no line break of its own.
      if (node instanceof Element element
          && element.isBlock()
          && !element.normalName().equals("li")) {
        text.append('\n');
      }
    }
  }
}
