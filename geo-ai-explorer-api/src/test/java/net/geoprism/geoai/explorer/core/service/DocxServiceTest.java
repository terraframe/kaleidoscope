package net.geoprism.geoai.explorer.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.util.List;

import org.apache.poi.xwpf.usermodel.ParagraphAlignment;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFHyperlinkRun;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.Test;

public class DocxServiceTest
{
  private static XWPFDocument render(String markdown) throws IOException
  {
    return new XWPFDocument(new ByteArrayInputStream(new DocxService().fromMarkdown("Plan Evaluation", markdown)));
  }

  private static XWPFParagraph find(XWPFDocument document, String text)
  {
    return document.getParagraphs().stream().filter(p -> p.getText().equals(text)).findFirst().orElseThrow(() -> new AssertionError("Missing " + text));
  }

  private static XWPFRun findRun(XWPFParagraph paragraph, String text)
  {
    return paragraph.getRuns().stream().filter(r -> r.text().equals(text)).findFirst().orElseThrow(() -> new AssertionError("Missing " + text));
  }

  @Test
  public void testHeadings() throws IOException
  {
    try (XWPFDocument document = render("## Economic Analysis\n\n### Costs\n\nText"))
    {
      assertEquals("Title", find(document, "Plan Evaluation").getStyle());
      assertEquals("Heading1", find(document, "Economic Analysis").getStyle());
      assertEquals("Heading2", find(document, "Costs").getStyle());
      assertNull(find(document, "Text").getStyle());
      assertEquals("heading 1", document.getStyles().getStyle("Heading1").getName());
    }
  }

  @Test
  public void testInlineFormatting() throws IOException
  {
    try (XWPFDocument document = render("The **net *benefits*** are\n`$1.2M` & a ≥ b < c."))
    {
      XWPFParagraph paragraph = find(document, "The net benefits are $1.2M & a ≥ b < c.");

      assertTrue(findRun(paragraph, "net ").isBold());
      assertTrue(findRun(paragraph, "benefits").isBold());
      assertTrue(findRun(paragraph, "benefits").isItalic());
      assertEquals("Consolas", findRun(paragraph, "$1.2M").getFontFamily());
    }
  }

  @Test
  public void testLists() throws IOException
  {
    String markdown = """
        1. One
           - Nested

           More of one
        2. Two

        Between

        3. Three
        """;

    try (XWPFDocument document = render(markdown))
    {
      XWPFParagraph one = find(document, "One");
      XWPFParagraph three = find(document, "Three");

      assertEquals("decimal", one.getNumFmt());
      assertEquals(one.getNumID(), find(document, "Two").getNumID());
      assertEquals("bullet", find(document, "Nested").getNumFmt());
      assertEquals(BigInteger.ONE, find(document, "Nested").getNumIlvl());
      assertNull(find(document, "More of one").getNumID());

      // A separate list, which keeps the number it was written with
      assertNotEquals(one.getNumID(), three.getNumID());
      assertEquals(BigInteger.valueOf(3), document.getNumbering().getNum(three.getNumID()).getCTNum().getLvlOverrideArray(0).getStartOverride().getVal());
    }
  }

  @Test
  public void testTable() throws IOException
  {
    String markdown = """
        | Plan | Cost |
        | ---- | ---: |
        | 4 - **Nonstructural** | $14.0M |
        | 7 - Low Scope | |

        After
        """;

    try (XWPFDocument document = render(markdown))
    {
      XWPFTable table = document.getTables().get(0);

      assertEquals(3, table.getNumberOfRows());
      assertTrue(table.getRow(0).isRepeatHeader());
      assertTrue(table.getRow(0).getCell(0).getParagraphs().get(0).getRuns().get(0).isBold());
      assertEquals("4 - Nonstructural", table.getRow(1).getCell(0).getText());
      assertEquals("$14.0M", table.getRow(1).getCell(1).getText());
      assertEquals(ParagraphAlignment.RIGHT, table.getRow(1).getCell(1).getParagraphs().get(0).getAlignment());
      assertEquals("", table.getRow(2).getCell(1).getText());
      find(document, "After");
    }
  }

  /**
   * The LLM's output must not load images or link to unsafe urls.
   */
  @Test
  public void testLinksAndImages() throws IOException
  {
    String markdown = """
        [safe](https://example.com/a)

        [unsafe](javascript:alert(1))

        [broken](<https://example.com/a b>)

        ![chart](http://169.254.169.254/latest/meta-data/)

        <img src="http://169.254.169.254/">
        """;

    try (XWPFDocument document = render(markdown))
    {
      XWPFHyperlinkRun link = (XWPFHyperlinkRun) find(document, "safe").getRuns().get(0);
      assertEquals("https://example.com/a", link.getHyperlink(document).getURL());

      for (String text : List.of("unsafe", "broken", "chart"))
      {
        assertTrue(find(document, text).getRuns().stream().noneMatch(XWPFHyperlinkRun.class::isInstance), text);
      }

      assertEquals(1, document.getHyperlinks().length);
      assertTrue(document.getAllPictures().isEmpty());
      assertTrue(document.getParagraphs().stream().anyMatch(p -> p.getText().contains("<img src=")));
    }
  }

  @Test
  public void testCodeBlock() throws IOException
  {
    try (XWPFDocument document = render("```\na\n  b\n```"))
    {
      find(document, "a\n  b");
    }
  }

  @Test
  public void testEmpty() throws IOException
  {
    try (XWPFDocument document = render(""))
    {
      assertEquals(1, document.getParagraphs().size());
    }
  }
}
