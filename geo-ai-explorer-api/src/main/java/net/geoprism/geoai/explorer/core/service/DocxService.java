package net.geoprism.geoai.explorer.core.service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Set;

import org.apache.poi.xwpf.usermodel.Borders;
import org.apache.poi.xwpf.usermodel.ParagraphAlignment;
import org.apache.poi.xwpf.usermodel.UnderlinePatterns;
import org.apache.poi.xwpf.usermodel.XWPFAbstractNum;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFNumbering;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFStyle;
import org.apache.poi.xwpf.usermodel.XWPFStyles;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.commonmark.Extension;
import org.commonmark.ext.gfm.tables.TableBlock;
import org.commonmark.ext.gfm.tables.TableCell;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.BlockQuote;
import org.commonmark.node.BulletList;
import org.commonmark.node.Code;
import org.commonmark.node.CustomBlock;
import org.commonmark.node.Emphasis;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.HardLineBreak;
import org.commonmark.node.Heading;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.IndentedCodeBlock;
import org.commonmark.node.Link;
import org.commonmark.node.Node;
import org.commonmark.node.OrderedList;
import org.commonmark.node.Paragraph;
import org.commonmark.node.SoftLineBreak;
import org.commonmark.node.StrongEmphasis;
import org.commonmark.node.Text;
import org.commonmark.node.ThematicBreak;
import org.commonmark.parser.Parser;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTAbstractNum;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTLvl;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTNumLvl;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPPrGeneral;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPageMar;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPageSz;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTRPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSectPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSpacing;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTStyle;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTblGrid;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STNumberFormat;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STStyleType;
import org.springframework.stereotype.Service;

import net.geoprism.geoai.explorer.core.model.GenericRestException;

/**
 * Renders markdown to a Word document, using Word's own heading styles, lists
 * and tables so the report can be edited and given a table of contents.
 *
 * The markdown comes from an LLM, so as in the PDF, raw HTML in it is shown as
 * written, links are limited to safe schemes, and images are not loaded: an
 * image is replaced by its description.
 */
@Service
public class DocxService
{
  private static final List<Extension> EXTENSIONS    = List.of(TablesExtension.create());

  private static final Set<String>     LINK_SCHEMES  = Set.of("http", "https", "mailto");

  private static final String          BODY_FONT     = "Calibri";

  private static final String          CODE_FONT     = "Consolas";

  private static final int             HEADINGS      = 5;

  /** Word lists have at most this many levels. */
  private static final int             LIST_LEVELS   = 9;

  /** Lengths are in twentieths of a point: 1440 to the inch. */
  private static final int             INCH          = 1440;

  private static final int             PAGE_WIDTH    = 17 * INCH / 2;

  private static final int             PAGE_HEIGHT   = 11 * INCH;

  private static final int             TEXT_WIDTH    = PAGE_WIDTH - 2 * INCH;

  private static final int             INDENT        = INCH / 4;

  private static final BigInteger      BULLETS       = BigInteger.ZERO;

  private static final BigInteger      NUMBERS       = BigInteger.ONE;

  private final Parser                 parser        = Parser.builder().extensions(EXTENSIONS).build();

  public byte[] fromMarkdown(String title, String markdown)
  {
    try (XWPFDocument document = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream())
    {
      document.getProperties().getCoreProperties().setTitle(title);

      setUpPage(document);
      createStyles(document);
      createNumbering(document);

      XWPFParagraph heading = document.createParagraph();
      heading.setStyle("Title");
      heading.createRun().setText(title);

      this.parser.parse(markdown).accept(new DocumentWriter(document));

      document.write(out);

      return out.toByteArray();
    }
    catch (IOException e)
    {
      throw new GenericRestException("Unable to create the report Word document", e);
    }
  }

  /** US letter with one inch margins, like the PDF. */
  private static void setUpPage(XWPFDocument document)
  {
    CTSectPr section = document.getDocument().getBody().addNewSectPr();

    CTPageSz size = section.addNewPgSz();
    size.setW(BigInteger.valueOf(PAGE_WIDTH));
    size.setH(BigInteger.valueOf(PAGE_HEIGHT));

    CTPageMar margins = section.addNewPgMar();
    margins.setTop(BigInteger.valueOf(INCH));
    margins.setBottom(BigInteger.valueOf(INCH));
    margins.setLeft(BigInteger.valueOf(INCH));
    margins.setRight(BigInteger.valueOf(INCH));
  }

  /** A new document has no styles, not even Word's built-in ones. */
  private static void createStyles(XWPFDocument document)
  {
    XWPFStyles styles = document.createStyles();

    CTStyle normal = createStyle("Normal", "Normal", 11, false, 0, 120);
    normal.setDefault(true);
    styles.addStyle(new XWPFStyle(normal));

    CTStyle title = createStyle("Title", "Title", 20, true, 0, 240);
    title.addNewBasedOn().setVal("Normal");
    styles.addStyle(new XWPFStyle(title));

    int[] sizes = { 15, 13, 12, 11, 11 };

    for (int level = 1; level <= HEADINGS; level++)
    {
      CTStyle heading = createStyle("Heading" + level, "heading " + level, sizes[level - 1], true, 240, 80);
      heading.addNewBasedOn().setVal("Normal");
      heading.addNewNext().setVal("Normal");
      heading.getPPr().addNewKeepNext();
      heading.getPPr().addNewOutlineLvl().setVal(BigInteger.valueOf(level - 1));
      styles.addStyle(new XWPFStyle(heading));
    }
  }

  private static CTStyle createStyle(String id, String name, int size, boolean bold, int before, int after)
  {
    CTStyle style = CTStyle.Factory.newInstance();
    style.setType(STStyleType.PARAGRAPH);
    style.setStyleId(id);
    style.addNewName().setVal(name);
    style.addNewQFormat();

    CTPPrGeneral paragraph = style.addNewPPr();
    CTSpacing spacing = paragraph.addNewSpacing();
    spacing.setBefore(BigInteger.valueOf(before));
    spacing.setAfter(BigInteger.valueOf(after));

    CTRPr run = style.addNewRPr();
    run.addNewRFonts().setAscii(BODY_FONT);
    run.getRFontsArray(0).setHAnsi(BODY_FONT);
    run.getRFontsArray(0).setCs(BODY_FONT);

    if (bold)
    {
      run.addNewB();
    }

    // Font sizes are in half points
    run.addNewSz().setVal(BigInteger.valueOf(size * 2L));

    return style;
  }

  private static void createNumbering(XWPFDocument document)
  {
    XWPFNumbering numbering = document.createNumbering();

    for (BigInteger id : List.of(BULLETS, NUMBERS))
    {
      CTAbstractNum list = CTAbstractNum.Factory.newInstance();
      list.setAbstractNumId(id);

      for (int i = 0; i < LIST_LEVELS; i++)
      {
        CTLvl level = list.addNewLvl();
        level.setIlvl(BigInteger.valueOf(i));
        level.addNewStart().setVal(BigInteger.ONE);
        level.addNewNumFmt().setVal(id.equals(BULLETS) ? STNumberFormat.BULLET : STNumberFormat.DECIMAL);
        level.addNewLvlText().setVal(id.equals(BULLETS) ? "•" : "%" + ( i + 1 ) + ".");

        var indent = level.addNewPPr().addNewInd();
        indent.setLeft(BigInteger.valueOf(listIndent(i)));
        indent.setHanging(BigInteger.valueOf(INDENT));
      }

      numbering.addAbstractNum(new XWPFAbstractNum(list));
    }
  }

  private static int listIndent(int level)
  {
    return 2 * INDENT * ( level + 1 );
  }

  /**
   * Writes a parsed markdown document to a Word document. Nodes it does not
   * handle, such as images, are replaced by their children.
   */
  private static class DocumentWriter extends AbstractVisitor
  {
    private final XWPFDocument document;

    /** Where text is written: the last paragraph, or a table cell's. */
    private XWPFParagraph      paragraph;

    private boolean            bold;

    private boolean            italic;

    private String             link;

    private int                quotes;

    /** The current list's level, or -1 outside of a list. */
    private int                level = -1;

    /**
     * The numbering of a list item that has no paragraph yet. Only its first
     * paragraph gets the bullet or number.
     */
    private BigInteger         marker;

    DocumentWriter(XWPFDocument document)
    {
      this.document = document;
    }

    private void startParagraph()
    {
      this.paragraph = this.document.createParagraph();

      int indent = 2 * INDENT * this.quotes;

      if (this.level >= 0)
      {
        indent += listIndent(this.level);
        this.paragraph.setSpacingAfter(60);
      }

      if (this.marker != null)
      {
        this.paragraph.setNumID(this.marker);
        this.paragraph.setNumILvl(BigInteger.valueOf(this.level));
        this.paragraph.setIndentationHanging(INDENT);
        this.marker = null;
      }

      if (indent > 0)
      {
        this.paragraph.setIndentationLeft(indent);
      }
    }

    private XWPFRun createRun()
    {
      XWPFRun run;

      if (this.link != null)
      {
        run = this.paragraph.createHyperlinkRun(this.link);
        run.setColor("0563C1");
        run.setUnderline(UnderlinePatterns.SINGLE);
      }
      else
      {
        run = this.paragraph.createRun();
      }

      if (this.bold)
      {
        run.setBold(true);
      }

      if (this.italic)
      {
        run.setItalic(true);
      }

      return run;
    }

    @Override
    public void visit(Heading heading)
    {
      this.startParagraph();

      // The report's title is its level 1 heading, so sections start at 2
      this.paragraph.setStyle("Heading" + Math.clamp(heading.getLevel() - 1, 1, HEADINGS));
      this.visitChildren(heading);
    }

    @Override
    public void visit(Paragraph node)
    {
      this.startParagraph();
      this.visitChildren(node);
    }

    @Override
    public void visit(BlockQuote quote)
    {
      this.quotes++;
      this.visitChildren(quote);
      this.quotes--;
    }

    @Override
    public void visit(BulletList list)
    {
      this.writeList(list, BULLETS, 1);
    }

    @Override
    public void visit(OrderedList list)
    {
      Integer start = list.getMarkerStartNumber();

      this.writeList(list, NUMBERS, start == null ? 1 : start);
    }

    private void writeList(Node list, BigInteger type, int start)
    {
      int parentLevel = this.level;
      this.level = Math.min(parentLevel + 1, LIST_LEVELS - 1);

      XWPFNumbering numbering = this.document.getNumbering();
      BigInteger id = numbering.addNum(type);

      // Without an override, Word continues the numbers of the previous list
      CTNumLvl override = numbering.getNum(id).getCTNum().addNewLvlOverride();
      override.setIlvl(BigInteger.valueOf(this.level));
      override.addNewStartOverride().setVal(BigInteger.valueOf(start));

      for (Node item = list.getFirstChild(); item != null; item = item.getNext())
      {
        this.marker = id;
        this.visitChildren(item);
      }

      this.marker = null;
      this.level = parentLevel;
    }

    @Override
    public void visit(FencedCodeBlock code)
    {
      this.writeCodeBlock(code.getLiteral());
    }

    @Override
    public void visit(IndentedCodeBlock code)
    {
      this.writeCodeBlock(code.getLiteral());
    }

    private void writeCodeBlock(String code)
    {
      this.startParagraph();
      this.writeCode(code.stripTrailing());
    }

    private void writeCode(String code)
    {
      XWPFRun run = this.createRun();
      run.setFontFamily(CODE_FONT);
      run.setFontSize(9);

      String[] lines = code.split("\n", -1);

      for (int i = 0; i < lines.length; i++)
      {
        if (i > 0)
        {
          run.addBreak();
        }

        run.setText(lines[i], i);
      }
    }

    @Override
    public void visit(HtmlBlock html)
    {
      this.startParagraph();
      this.createRun().setText(html.getLiteral());
    }

    @Override
    public void visit(ThematicBreak line)
    {
      this.startParagraph();
      this.paragraph.setBorderBottom(Borders.SINGLE);
    }

    @Override
    public void visit(CustomBlock block)
    {
      if (block instanceof TableBlock)
      {
        this.writeTable(block);
      }
      else
      {
        this.visitChildren(block);
      }
    }

    private void writeTable(Node block)
    {
      // Table -> head and body -> rows -> cells. The parser gives every row as
      // many cells as the header.
      Node header = block.getFirstChild().getFirstChild();
      int columns = 0;

      for (Node cell = header.getFirstChild(); cell != null; cell = cell.getNext())
      {
        columns++;
      }

      XWPFTable table = this.document.createTable(1, columns);
      table.setWidth("100%");

      CTTblGrid grid = table.getCTTbl().getTblGrid() != null ? table.getCTTbl().getTblGrid() : table.getCTTbl().addNewTblGrid();

      while (grid.sizeOfGridColArray() < columns)
      {
        grid.addNewGridCol();
      }

      for (int i = 0; i < columns; i++)
      {
        grid.getGridColArray(i).setW(BigInteger.valueOf(TEXT_WIDTH / columns));
      }

      boolean first = true;

      for (Node part = block.getFirstChild(); part != null; part = part.getNext())
      {
        for (Node row = part.getFirstChild(); row != null; row = row.getNext())
        {
          XWPFTableRow tableRow = first ? table.getRow(0) : table.createRow();
          tableRow.setCantSplitRow(true);
          tableRow.setRepeatHeader(first);

          int column = 0;

          for (Node cell = row.getFirstChild(); cell != null; cell = cell.getNext())
          {
            this.writeCell(tableRow.getCell(column++), (TableCell) cell);
          }

          first = false;
        }
      }

      // Keeps the table apart from what follows, including another table
      this.document.createParagraph().setSpacingAfter(0);
    }

    private void writeCell(XWPFTableCell tableCell, TableCell cell)
    {
      this.paragraph = tableCell.getParagraphs().isEmpty() ? tableCell.addParagraph() : tableCell.getParagraphs().get(0);
      this.paragraph.setSpacingAfter(0);

      if (cell.getAlignment() == TableCell.Alignment.RIGHT)
      {
        this.paragraph.setAlignment(ParagraphAlignment.RIGHT);
      }
      else if (cell.getAlignment() == TableCell.Alignment.CENTER)
      {
        this.paragraph.setAlignment(ParagraphAlignment.CENTER);
      }

      if (cell.isHeader())
      {
        tableCell.setColor("EEEEEE");
      }

      this.bold = cell.isHeader();
      this.visitChildren(cell);
      this.bold = false;
    }

    @Override
    public void visit(Text text)
    {
      this.createRun().setText(text.getLiteral());
    }

    @Override
    public void visit(Code code)
    {
      this.writeCode(code.getLiteral());
    }

    @Override
    public void visit(HtmlInline html)
    {
      // Markdown tables have no other way to break a line
      if (html.getLiteral().matches("(?i)<br\\s*/?>"))
      {
        this.createRun().addBreak();
      }
      else
      {
        this.createRun().setText(html.getLiteral());
      }
    }

    @Override
    public void visit(SoftLineBreak lineBreak)
    {
      this.createRun().setText(" ");
    }

    @Override
    public void visit(HardLineBreak lineBreak)
    {
      this.createRun().addBreak();
    }

    @Override
    public void visit(StrongEmphasis strong)
    {
      boolean outer = this.bold;

      this.bold = true;
      this.visitChildren(strong);
      this.bold = outer;
    }

    @Override
    public void visit(Emphasis emphasis)
    {
      boolean outer = this.italic;

      this.italic = true;
      this.visitChildren(emphasis);
      this.italic = outer;
    }

    @Override
    public void visit(Link node)
    {
      this.link = isSafeLink(node.getDestination()) ? node.getDestination() : null;
      this.visitChildren(node);
      this.link = null;
    }

    private static boolean isSafeLink(String url)
    {
      try
      {
        String scheme = new URI(url).getScheme();

        return scheme != null && LINK_SCHEMES.contains(scheme.toLowerCase());
      }
      catch (URISyntaxException e)
      {
        return false;
      }
    }
  }
}
