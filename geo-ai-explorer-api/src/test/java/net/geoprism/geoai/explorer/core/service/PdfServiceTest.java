package net.geoprism.geoai.explorer.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

public class PdfServiceTest
{
  @Test
  public void testFromMarkdown()
  {
    String markdown = """
        ## National Economic Development (NED) Analysis

        The recommended plan has **net benefits** of $1.2M & a BCR of 2.4 < 3.

        | Plan | Cost |
        | ---- | ---- |
        | 4 - Nonstructural Plan | 2011 |
        | 7 - Low Scope Plan | 392.8 |

        <img src="http://169.254.169.254/latest/meta-data/">
        """;

    byte[] pdf = new PdfService().fromMarkdown("Plan Evaluation", markdown);

    assertTrue(pdf.length > 0);
    assertTrue(new String(pdf, 0, 5, StandardCharsets.US_ASCII).equals("%PDF-"));
  }

  /**
   * The url sanitizer keeps http urls, so a markdown image in the LLM's output
   * reaches the renderer as an <img>: it must not make the server fetch it.
   */
  @Test
  public void testDoesNotFetchImages() throws IOException
  {
    AtomicInteger requests = new AtomicInteger();

    HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext("/", exchange -> {
      requests.incrementAndGet();
      exchange.sendResponseHeaders(404, -1);
      exchange.close();
    });
    server.start();

    try
    {
      String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/image.png";

      byte[] pdf = new PdfService().fromMarkdown("Plan Evaluation", "Before ![chart](" + url + ") after");

      assertTrue(new String(pdf, 0, 5, StandardCharsets.US_ASCII).equals("%PDF-"));
      assertEquals(0, requests.get(), "The PDF renderer fetched " + url);
    }
    finally
    {
      server.stop(0);
    }
  }

  /**
   * LLMs often write typographic characters, such as the non-breaking hyphen
   * in "flood\u2011scenario", that the PDF standard fonts have no glyph for and
   * would draw as '#'. The bundled fonts draw them as written.
   */
  @Test
  public void testTypographicCharacters() throws IOException
  {
    String markdown = """
        The two flood\u2011scenario alternatives cost \u2265\u00a0$1.2M \u2212 about\u202f\u2248 2\u20133 times more \u2192 \u201cnet\u201d benefits\u2026

        `damage \u2264 1.0`
        """;

    String text = text(new PdfService().fromMarkdown("Plan Evaluation \u2013 Alternatives", markdown));

    assertFalse(text.contains("#"), text);

    for (String expected : List.of("flood\u2011scenario", "\u2265", "\u2212", "\u2248", "\u2192", "\u201cnet\u201d", "damage \u2264 1.0", "Plan Evaluation \u2013 Alternatives"))
    {
      assertTrue(text.contains(expected), "Missing " + expected + " in: " + text);
    }
  }

  @Test
  public void testToDrawable()
  {
    // Drawable characters are kept as written
    assertEquals("flood\u2011scenario \u2265 \u2192 \u00e2", PdfService.toDrawable("flood\u2011scenario \u2265 \u2192 \u00e2"));
    assertEquals("line one\nline two\ttab", PdfService.toDrawable("line one\nline two\ttab"));
    assertNull(PdfService.toDrawable(null));

    // Characters DejaVu Serif lacks get a stand-in
    assertEquals("Required: Yes", PdfService.toDrawable("Required: \u2713"));
    assertEquals("start", PdfService.toDrawable("\ufeffstart"));
  }

  private static String text(byte[] pdf) throws IOException
  {
    try (PDDocument document = Loader.loadPDF(pdf))
    {
      return new PDFTextStripper().getText(document);
    }
  }
}
