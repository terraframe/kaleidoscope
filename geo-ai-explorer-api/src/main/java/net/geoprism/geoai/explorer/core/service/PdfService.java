package net.geoprism.geoai.explorer.core.service;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.text.Normalizer;
import java.util.List;
import java.util.Map;

import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.fontbox.ttf.CmapLookup;
import org.apache.pdfbox.io.RandomAccessReadBuffer;

import org.commonmark.Extension;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;
import org.jsoup.Jsoup;
import org.jsoup.helper.W3CDom;
import org.springframework.stereotype.Service;

import com.openhtmltopdf.outputdevice.helper.BaseRendererBuilder.FontStyle;
import com.openhtmltopdf.outputdevice.helper.ExternalResourceControlPriority;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;

import net.geoprism.geoai.explorer.core.model.GenericRestException;

/**
 * Renders markdown to a PDF: markdown -> HTML (commonmark), parsed into a
 * well-formed DOM (jsoup, since openhtmltopdf needs XHTML), then laid out as
 * a PDF (openhtmltopdf).
 *
 * The text is set in DejaVu Serif and DejaVu Sans Mono, bundled in
 * resources/fonts, rather than the PDF standard fonts, which only cover the
 * WinAnsi (windows-1252) character set: openhtmltopdf draws a character no
 * font has as '#', and LLM output often has typographic characters outside
 * WinAnsi, such as non-breaking hyphens.
 */
@Service
public class PdfService
{
  private static final List<Extension> EXTENSIONS = List.of(TablesExtension.create());

  private static final String          STYLES     = """
      @page { size: letter; margin: 1in; }
      body { font-family: 'DejaVu Serif'; font-size: 11pt; line-height: 1.4; }
      h1 { font-size: 20pt; margin-bottom: 0.5em; }
      h2 { font-size: 15pt; margin-top: 1.5em; }
      h3 { font-size: 12pt; margin-top: 1.2em; }
      table { border-collapse: collapse; width: 100%; margin: 1em 0; -fs-table-paginate: paginate; }
      th, td { border: 1px solid #999; padding: 4px 6px; text-align: left; vertical-align: top; }
      th { background: #eee; }
      pre, code { font-family: 'DejaVu Sans Mono', 'DejaVu Serif'; font-size: 9pt; }
      pre { white-space: pre-wrap; }
      """;

  private static final String          SERIF      = "DejaVu Serif";

  private static final String          MONO       = "DejaVu Sans Mono";

  /**
   * Stand-ins for characters LLMs write that DejaVu Serif has no glyph for.
   */
  private static final Map<Integer, String> REPLACEMENTS = Map.of( //
      0xFEFF, "", // zero-width no-break space
      0x2713, "Yes", // check mark
      0x2714, "Yes", // heavy check mark
      0x2717, "No", // ballot x
      0x2718, "No"); // heavy ballot x

  /**
   * The bundled fonts, read once. Each render parses them again from these
   * bytes, as openhtmltopdf ties a loaded font to one document.
   */
  private record BundledFont(String family, int weight, FontStyle style, byte[] data)
  {
  }

  private static final class Fonts
  {
    private static final List<BundledFont> ALL = List.of( //
        load(SERIF, 400, FontStyle.NORMAL, "DejaVuSerif.ttf"), //
        load(SERIF, 700, FontStyle.NORMAL, "DejaVuSerif-Bold.ttf"), //
        load(SERIF, 400, FontStyle.ITALIC, "DejaVuSerif-Italic.ttf"), //
        load(SERIF, 700, FontStyle.ITALIC, "DejaVuSerif-BoldItalic.ttf"), //
        load(MONO, 400, FontStyle.NORMAL, "DejaVuSansMono.ttf"), //
        load(MONO, 700, FontStyle.NORMAL, "DejaVuSansMono-Bold.ttf"));

    /**
     * The serif fonts' character maps. Text is set in serif, and code falls
     * back to it, so a character is drawable when every serif style has it.
     */
    private static final List<CmapLookup> SERIF_CMAPS = ALL.stream() //
        .filter(font -> font.family().equals(SERIF)) //
        .map(font -> cmap(font.data())) //
        .toList();

    private static BundledFont load(String family, int weight, FontStyle style, String file)
    {
      try (InputStream stream = PdfService.class.getResourceAsStream("/fonts/" + file))
      {
        if (stream == null)
        {
          throw new IllegalStateException("Missing bundled font: /fonts/" + file);
        }

        return new BundledFont(family, weight, style, stream.readAllBytes());
      }
      catch (IOException e)
      {
        throw new UncheckedIOException("Unable to read bundled font /fonts/" + file, e);
      }
    }

    private static CmapLookup cmap(byte[] data)
    {
      try
      {
        TrueTypeFont font = new TTFParser().parse(new RandomAccessReadBuffer(data));

        return font.getUnicodeCmapLookup();
      }
      catch (IOException e)
      {
        throw new UncheckedIOException("Unable to read a bundled font's character map", e);
      }
    }

    private static boolean canDraw(int codePoint)
    {
      return SERIF_CMAPS.stream().allMatch(cmap -> cmap.getGlyphId(codePoint) != 0);
    }
  }

  private final Parser                 parser     = Parser.builder().extensions(EXTENSIONS).build();

  /*
   * The markdown comes from an LLM, so raw HTML in it is escaped rather than
   * rendered, and unsafe link urls are stripped. This does not stop markdown
   * images such as ![](http://...): the sanitizer keeps http and https urls,
   * so fromMarkdown also denies the PDF renderer every external resource.
   */
  private final HtmlRenderer           renderer   = HtmlRenderer.builder() //
      .extensions(EXTENSIONS) //
      .escapeHtml(true) //
      .sanitizeUrls(true) //
      .build();

  public byte[] fromMarkdown(String title, String markdown)
  {
    title = toDrawable(title);
    markdown = toDrawable(markdown);

    String body = this.renderer.render(this.parser.parse(markdown));

    org.jsoup.nodes.Document html = Jsoup.parse("<html><head><meta charset=\"utf-8\"/></head><body></body></html>");
    html.title(title);
    html.head().appendElement("style").text(STYLES);
    html.body().appendElement("h1").text(title);
    html.body().append(body);

    try (ByteArrayOutputStream out = new ByteArrayOutputStream())
    {
      PdfRendererBuilder builder = new PdfRendererBuilder();
      builder.useFastMode();

      // The document is self-contained (inline styles, bundled fonts), so the
      // renderer never needs to load a url. Denying them all stops an image in
      // the LLM's markdown from making the server fetch it.
      builder.useExternalResourceAccessControl((uri, type) -> false, ExternalResourceControlPriority.RUN_BEFORE_RESOLVING_URI);
      builder.useExternalResourceAccessControl((uri, type) -> false, ExternalResourceControlPriority.RUN_AFTER_RESOLVING_URI);

      for (BundledFont font : Fonts.ALL)
      {
        builder.useFont(() -> new ByteArrayInputStream(font.data()), font.family(), font.weight(), font.style(), true);
      }

      builder.withW3cDocument(new W3CDom().fromJsoup(html), null);
      builder.toStream(out);
      builder.run();

      return out.toByteArray();
    }
    catch (IOException e)
    {
      throw new GenericRestException("Unable to create the report PDF", e);
    }
  }

  /**
   * The text with each character the bundled fonts cannot draw replaced by a
   * stand-in: one from {@link #REPLACEMENTS}, else its compatibility
   * decomposition without the parts the fonts cannot draw. A character with
   * neither is kept, and is drawn as '#'.
   */
  static String toDrawable(String text)
  {
    if (text == null)
    {
      return null;
    }

    StringBuilder builder = new StringBuilder(text.length());

    text.codePoints().forEach(codePoint -> {
      if (isDrawable(codePoint))
      {
        builder.appendCodePoint(codePoint);
      }
      else if (REPLACEMENTS.containsKey(codePoint))
      {
        builder.append(REPLACEMENTS.get(codePoint));
      }
      else
      {
        StringBuilder drawable = new StringBuilder();

        Normalizer.normalize(Character.toString(codePoint), Normalizer.Form.NFKD).codePoints() //
            .filter(PdfService::isDrawable) //
            .forEach(drawable::appendCodePoint);

        builder.append(drawable.length() > 0 ? drawable : Character.toString(codePoint));
      }
    });

    return builder.toString();
  }

  /**
   * Control characters such as line breaks are layout, not glyphs, so the
   * fonts have none for them.
   */
  private static boolean isDrawable(int codePoint)
  {
    return Character.isISOControl(codePoint) || Fonts.canDraw(codePoint);
  }
}
