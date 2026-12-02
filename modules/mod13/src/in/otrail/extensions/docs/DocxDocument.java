package in.otrail.extensions.docs;

import android.text.Layout;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.AlignmentSpan;
import android.text.style.BulletSpan;
import android.text.style.StyleSpan;
import android.text.style.UnderlineSpan;
import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Minimal WordprocessingML reader/writer used by the docs module.
 *
 * <p>The whole OOXML package is retained byte-for-byte except
 * {@code word/document.xml} (and {@code word/numbering.xml} when bullet lists
 * are written). The body is projected into paragraphs and runs for editing.
 * Tables are flattened to their paragraphs and inline images, text boxes,
 * headers and footers are not projected into the editable body; those limits are
 * documented in the module README. Unsaved package parts are preserved on disk
 * because the original ZIP entries are copied during save.</p>
 */
final class DocxDocument {
  private static final String NS_W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
  private static final String DOCUMENT = "word/document.xml";
  private static final String NUMBERING = "word/numbering.xml";
  private static final String CONTENT_TYPES = "[Content_Types].xml";
  private static final String DOCUMENT_RELS = "word/_rels/document.xml.rels";
  private static final long MAX_ENTRY_BYTES = 16L * 1024 * 1024;
  private static final long MAX_TOTAL_BYTES = 48L * 1024 * 1024;
  private static final int MAX_ENTRIES = 2048;

  private static final String NUMBERING_XML =
      "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
      + "<w:numbering xmlns:w=\"" + NS_W + "\">"
      + "<w:abstractNum w:abstractNumId=\"0\"><w:multiLevelType w:val=\"hybridMultilevel\"/>"
      + "<w:lvl w:ilvl=\"0\"><w:start w:val=\"1\"/><w:numFmt w:val=\"bullet\"/>"
      + "<w:lvlText w:val=\"\u2022\"/><w:lvlJc w:val=\"left\"/>"
      + "<w:pPr><w:ind w:left=\"720\" w:hanging=\"360\"/></w:pPr>"
      + "<w:rPr><w:rFonts w:ascii=\"Symbol\" w:hAnsi=\"Symbol\" w:hint=\"default\"/></w:rPr>"
      + "</w:lvl></w:abstractNum>"
      + "<w:num w:numId=\"1\"><w:abstractNumId w:val=\"0\"/></w:num>"
      + "</w:numbering>";

  private static final String DEFAULT_SECTION =
      "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>"
      + "<w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\""
      + " w:header=\"708\" w:footer=\"708\" w:gutter=\"0\"/></w:sectPr>";

  static final class Run {
    String text = "";
    boolean bold;
    boolean italic;
    boolean underline;
    int color = -1;

    boolean same(Run other) {
      return other != null && bold == other.bold && italic == other.italic
          && underline == other.underline && color == other.color;
    }
  }

  static final class Block {
    int heading;
    boolean bullet;
    String alignment = "";
    final List<Run> runs = new ArrayList<>();

    String text() {
      StringBuilder text = new StringBuilder();
      for (Run run : runs) text.append(run.text);
      return text.toString();
    }
  }

  private final Map<String, byte[]> entries = new LinkedHashMap<>();
  private final List<Block> blocks = new ArrayList<>();
  private String section;

  private DocxDocument() {}

  List<Block> blocks() {
    return blocks;
  }

  int partCount() {
    return entries.size();
  }

  // ------------------------------------------------------------------ create

  /** A small but valid DOCX package, so a new document opens in Word. */
  static DocxDocument empty() throws Exception {
    DocxDocument document = new DocxDocument();
    document.entries.put(CONTENT_TYPES, contentTypes().getBytes("UTF-8"));
    document.entries.put("_rels/.rels", rootRels().getBytes("UTF-8"));
    document.entries.put(DOCUMENT_RELS, documentRels().getBytes("UTF-8"));
    document.entries.put("docProps/core.xml", coreProps().getBytes("UTF-8"));
    document.entries.put("docProps/app.xml", appProps().getBytes("UTF-8"));
    document.entries.put("word/styles.xml", styles().getBytes("UTF-8"));
    document.blocks.add(new Block());
    return document;
  }

  private static String contentTypes() {
    return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
        + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
        + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
        + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
        + "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>"
        + "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>"
        + "<Override PartName=\"/docProps/core.xml\" ContentType=\"application/vnd.openxmlformats-package.core-properties+xml\"/>"
        + "<Override PartName=\"/docProps/app.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.extended-properties+xml\"/>"
        + "</Types>";
  }

  private static String rootRels() {
    return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
        + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
        + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>"
        + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties\" Target=\"docProps/core.xml\"/>"
        + "<Relationship Id=\"rId3\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/extended-properties\" Target=\"docProps/app.xml\"/>"
        + "</Relationships>";
  }

  private static String documentRels() {
    return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
        + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
        + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>"
        + "</Relationships>";
  }

  private static String coreProps() {
    String stamp = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        .format(new Date());
    return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
        + "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\""
        + " xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:dcterms=\"http://purl.org/dc/terms/\""
        + " xmlns:dcmitype=\"http://purl.org/dc/dcmitype/\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">"
        + "<dc:title/>"
        + "<dc:creator>oTraiL DOCS</dc:creator>"
        + "<cp:lastModifiedBy>oTraiL DOCS</cp:lastModifiedBy>"
        + "<dcterms:created xsi:type=\"dcterms:W3CDTF\">" + stamp + "</dcterms:created>"
        + "<dcterms:modified xsi:type=\"dcterms:W3CDTF\">" + stamp + "</dcterms:modified>"
        + "</cp:coreProperties>";
  }

  private static String appProps() {
    return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
        + "<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/extended-properties\""
        + " xmlns:vt=\"http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes\">"
        + "<Application>oTraiL DOCS</Application>"
        + "</Properties>";
  }

  private static String styles() {
    return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
        + "<w:styles xmlns:w=\"" + NS_W + "\">"
        + "<w:docDefaults><w:rPrDefault><w:rPr><w:sz w:val=\"22\"/>"
        + "<w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\"/></w:rPr></w:rPrDefault></w:docDefaults>"
        + "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\">"
        + "<w:name w:val=\"Normal\"/><w:qFormat/></w:style>"
        + headingStyle(1, 36, 240, 120)
        + headingStyle(2, 30, 200, 100)
        + headingStyle(3, 26, 160, 80)
        + "<w:style w:type=\"paragraph\" w:styleId=\"ListParagraph\">"
        + "<w:name w:val=\"List Paragraph\"/><w:basedOn w:val=\"Normal\"/>"
        + "<w:pPr><w:ind w:left=\"720\"/></w:pPr></w:style>"
        + "</w:styles>";
  }

  private static String headingStyle(int level, int halfPoints, int before, int after) {
    return "<w:style w:type=\"paragraph\" w:styleId=\"Heading" + level + "\">"
        + "<w:name w:val=\"heading " + level + "\"/><w:basedOn w:val=\"Normal\"/><w:qFormat/>"
        + "<w:pPr><w:keepNext/><w:spacing w:before=\"" + before + "\" w:after=\"" + after + "\"/>"
        + "<w:outlineLvl w:val=\"" + (level - 1) + "\"/></w:pPr>"
        + "<w:rPr><w:b/><w:sz w:val=\"" + halfPoints + "\"/></w:rPr></w:style>";
  }

  // ------------------------------------------------------------------ load

  static DocxDocument load(InputStream raw) throws Exception {
    DocxDocument document = new DocxDocument();
    long total = 0;
    int count = 0;
    try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(raw))) {
      ZipEntry entry;
      byte[] buffer = new byte[8192];
      while ((entry = zip.getNextEntry()) != null) {
        String name = entry.getName();
        if (name == null || name.endsWith("/")) continue;
        if (++count > MAX_ENTRIES) throw new IOException("DOCX has too many parts to open safely");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        long entryTotal = 0;
        int read;
        while ((read = zip.read(buffer)) != -1) {
          entryTotal += read;
          total += read;
          if (entryTotal > MAX_ENTRY_BYTES || total > MAX_TOTAL_BYTES) {
            throw new IOException("DOCX is too large to open safely");
          }
          out.write(buffer, 0, read);
        }
        document.entries.put(name, out.toByteArray());
      }
    }
    byte[] xml = document.entries.get(DOCUMENT);
    if (xml == null) throw new IOException("Not a Word document: word/document.xml is missing");
    document.parse(xml);
    return document;
  }

  private void parse(byte[] xml) throws Exception {
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setNamespaceAware(true);
    factory.setExpandEntityReferences(false);
    try {
      factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
      factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
    } catch (Exception ignored) {
      // Older platform parsers may not know these features; the size caps still apply.
    }
    Document dom = factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
    Element root = dom.getDocumentElement();
    Element body = first(root, "body");
    if (body == null) throw new IOException("DOCX body is missing");

    NodeList paragraphs = body.getElementsByTagNameNS(NS_W, "p");
    for (int index = 0; index < paragraphs.getLength(); index++) {
      Element paragraph = (Element) paragraphs.item(index);
      Block block = new Block();
      parseParagraph(paragraph, block);
      blocks.add(block);
    }
    for (Node node = body.getFirstChild(); node != null; node = node.getNextSibling()) {
      if (node instanceof Element && "sectPr".equals(local((Element) node))) {
        try {
          section = serialize((Element) node);
        } catch (Exception ignored) {
          // Page setup is optional; a default section is written when absent.
        }
      }
    }
    if (blocks.isEmpty()) blocks.add(new Block());
  }

  private void parseParagraph(Element paragraph, Block block) {
    Element properties = first(paragraph, "pPr");
    if (properties != null) {
      Element style = first(properties, "pStyle");
      if (style != null) block.heading = headingFor(value(style));
      if (first(properties, "numPr") != null) block.bullet = true;
      Element outline = first(properties, "outlineLvl");
      if (block.heading == 0 && outline != null) {
        int level = number(value(outline), -1);
        if (level >= 0 && level < 3) block.heading = level + 1;
      }
      Element justification = first(properties, "jc");
      if (justification != null) {
        String value = value(justification);
        if ("center".equals(value) || "right".equals(value) || "both".equals(value)
            || "start".equals(value) || "end".equals(value)) {
          block.alignment = "end".equals(value) ? "right" : value;
        }
      }
    }
    collectRuns(paragraph, block);

    // Some producers store a bullet glyph as text instead of a numbering reference.
    String text = block.text();
    if (!block.bullet && (text.startsWith("\u2022 ") || text.startsWith("\u2022\t"))) {
      block.bullet = true;
      stripPrefix(block, text.startsWith("\u2022\t") ? "\u2022\t" : "\u2022 ");
    }
  }

  private static void collectRuns(Element parent, Block block) {
    for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
      if (!(node instanceof Element)) continue;
      Element element = (Element) node;
      String name = local(element);
      if ("r".equals(name)) {
        parseRun(element, block);
      } else if ("hyperlink".equals(name) || "ins".equals(name) || "smartTag".equals(name)
          || "sdt".equals(name) || "sdtContent".equals(name) || "fldSimple".equals(name)
          || "customXml".equals(name)) {
        collectRuns(element, block);
      }
    }
  }

  private static void parseRun(Element element, Block block) {
    Run run = new Run();
    Element properties = first(element, "rPr");
    if (properties != null) {
      run.bold = flag(first(properties, "b"));
      run.italic = flag(first(properties, "i"));
      Element underline = first(properties, "u");
      run.underline = underline != null && !"none".equalsIgnoreCase(value(underline));
      Element color = first(properties, "color");
      if (color != null) run.color = parseColor(value(color));
    }
    StringBuilder text = new StringBuilder();
    for (Node node = element.getFirstChild(); node != null; node = node.getNextSibling()) {
      if (!(node instanceof Element)) continue;
      Element child = (Element) node;
      String name = local(child);
      if ("t".equals(name)) {
        text.append(child.getTextContent() == null ? "" : child.getTextContent());
      } else if ("tab".equals(name)) {
        text.append('\t');
      } else if ("br".equals(name) || "cr".equals(name)) {
        text.append(' ');
      } else if ("noBreakHyphen".equals(name)) {
        text.append('-');
      }
    }
    if (text.length() == 0) return;
    String value = text.toString().replace('\n', ' ').replace('\r', ' ');
    Run previous = block.runs.isEmpty() ? null : block.runs.get(block.runs.size() - 1);
    if (previous != null && previous.same(run)) {
      previous.text += value;
    } else {
      run.text = value;
      block.runs.add(run);
    }
  }

  private static void stripPrefix(Block block, String prefix) {
    int remaining = prefix.length();
    for (int index = 0; index < block.runs.size() && remaining > 0; index++) {
      Run run = block.runs.get(index);
      if (run.text.length() <= remaining) {
        remaining -= run.text.length();
        block.runs.remove(index--);
      } else {
        run.text = run.text.substring(remaining);
        remaining = 0;
      }
    }
  }

  // ------------------------------------------------------------------ save

  byte[] save(List<Block> newBlocks) throws Exception {
    StringBuilder xml = new StringBuilder(Math.max(4096, newBlocks.size() * 160));
    xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>");
    xml.append("<w:document xmlns:w=\"").append(NS_W).append("\"")
        .append(" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">")
        .append("<w:body>");
    boolean bullets = false;
    for (Block block : newBlocks) {
      if (block.bullet) bullets = true;
      appendParagraph(xml, block);
    }
    xml.append(section == null || section.isEmpty() ? DEFAULT_SECTION : section);
    xml.append("</w:body></w:document>");

    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try (ZipOutputStream zip = new ZipOutputStream(out)) {
      for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
        String name = entry.getKey();
        if (DOCUMENT.equals(name)) continue;
        if (NUMBERING.equals(name) && bullets) continue;
        byte[] data = entry.getValue();
        if (CONTENT_TYPES.equals(name) && bullets) data = withNumberingContentType(data);
        if (DOCUMENT_RELS.equals(name) && bullets) data = withNumberingRelationship(data);
        put(zip, name, data);
      }
      put(zip, DOCUMENT, xml.toString().getBytes("UTF-8"));
      if (bullets) put(zip, NUMBERING, NUMBERING_XML.getBytes("UTF-8"));
    }
    return out.toByteArray();
  }

  private static void appendParagraph(StringBuilder xml, Block block) {
    xml.append("<w:p>");
    StringBuilder properties = new StringBuilder();
    if (block.heading > 0) {
      properties.append("<w:pStyle w:val=\"Heading").append(Math.min(3, block.heading)).append("\"/>");
    }
    if (block.bullet) {
      properties.append("<w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\"1\"/></w:numPr>");
    }
    if (!block.alignment.isEmpty()) {
      properties.append("<w:jc w:val=\"").append(escape(block.alignment)).append("\"/>");
    }
    if (properties.length() > 0) xml.append("<w:pPr>").append(properties).append("</w:pPr>");
    for (Run run : block.runs) appendRun(xml, run);
    xml.append("</w:p>");
  }

  private static void appendRun(StringBuilder xml, Run run) {
    if (run == null || run.text == null || run.text.isEmpty()) return;
    xml.append("<w:r>");
    StringBuilder properties = new StringBuilder();
    if (run.bold) properties.append("<w:b/>");
    if (run.italic) properties.append("<w:i/>");
    if (run.underline) properties.append("<w:u w:val=\"single\"/>");
    if (run.color != -1) {
      properties.append("<w:color w:val=\"")
          .append(String.format(Locale.US, "%06X", run.color & 0xffffff)).append("\"/>");
    }
    if (properties.length() > 0) xml.append("<w:rPr>").append(properties).append("</w:rPr>");
    String text = run.text.replace('\n', ' ').replace('\r', ' ');
    int start = 0;
    for (int index = 0; index <= text.length(); index++) {
      if (index == text.length() || text.charAt(index) == '\t') {
        if (index > start) appendText(xml, text.substring(start, index));
        if (index < text.length()) xml.append("<w:tab/>");
        start = index + 1;
      }
    }
    xml.append("</w:r>");
  }

  private static void appendText(StringBuilder xml, String text) {
    xml.append("<w:t xml:space=\"preserve\">").append(escape(text)).append("</w:t>");
  }

  private static void put(ZipOutputStream zip, String name, byte[] data) throws IOException {
    zip.putNextEntry(new ZipEntry(name));
    zip.write(data);
    zip.closeEntry();
  }

  private static byte[] withNumberingContentType(byte[] data) throws IOException {
    String xml = new String(data, "UTF-8");
    if (xml.contains("/word/numbering.xml")) return data;
    int index = xml.lastIndexOf("</Types>");
    if (index < 0) return data;
    String addition = "<Override PartName=\"/word/numbering.xml\" ContentType=\""
        + "application/vnd.openxmlformats-officedocument.wordprocessingml.numbering+xml\"/>";
    return (xml.substring(0, index) + addition + xml.substring(index)).getBytes("UTF-8");
  }

  private static byte[] withNumberingRelationship(byte[] data) throws IOException {
    String xml = new String(data, "UTF-8");
    if (xml.contains("/relationships/numbering")) return data;
    int index = xml.lastIndexOf("</Relationships>");
    if (index < 0) return data;
    String addition = "<Relationship Id=\"rIdDocsNumbering\" Type=\""
        + "http://schemas.openxmlformats.org/officeDocument/2006/relationships/numbering\""
        + " Target=\"numbering.xml\"/>";
    return (xml.substring(0, index) + addition + xml.substring(index)).getBytes("UTF-8");
  }

  // ------------------------------------------------------------------ spans <-> blocks

  /** Project parsed blocks into editable text with document-formatting spans. */
  static SpannableStringBuilder spansFor(List<Block> blocks, float baseSizePx) {
    SpannableStringBuilder out = new SpannableStringBuilder();
    for (int index = 0; index < blocks.size(); index++) {
      Block block = blocks.get(index);
      int start = out.length();
      out.append(block.text());
      int end = out.length();
      if (block.heading > 0 && end > start) {
        out.setSpan(new DocxSpans.Heading(block.heading, baseSizePx), start, end,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      }
      if (block.bullet && end > start) {
        out.setSpan(new BulletSpan(18, 0xff01ff1f), start, end,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      }
      if (!block.alignment.isEmpty() && end > start) {
        if ("both".equals(block.alignment)) {
          out.setSpan(new DocxSpans.Justify(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        } else {
          Layout.Alignment alignment = "center".equals(block.alignment)
              ? Layout.Alignment.ALIGN_CENTER
              : "right".equals(block.alignment) ? Layout.Alignment.ALIGN_OPPOSITE
              : Layout.Alignment.ALIGN_NORMAL;
          if (alignment != Layout.Alignment.ALIGN_NORMAL) {
            out.setSpan(new AlignmentSpan.Standard(alignment), start, end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
          }
        }
      }
      for (Run run : block.runs) {
        if (run.text.isEmpty()) continue;
        int runEnd = Math.min(end, start + run.text.length());
        if (run.bold) {
          out.setSpan(new StyleSpan(android.graphics.Typeface.BOLD), start, runEnd,
              Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (run.italic) {
          out.setSpan(new StyleSpan(android.graphics.Typeface.ITALIC), start, runEnd,
              Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (run.underline) {
          out.setSpan(new UnderlineSpan(), start, runEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (run.color != -1) {
          out.setSpan(new DocxSpans.Color(run.color), start, runEnd,
              Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        start = runEnd;
      }
      if (index < blocks.size() - 1) out.append('\n');
    }
    return out;
  }

  /** Project the live editor back into paragraphs and runs for serialisation. */
  static List<Block> blocksFrom(CharSequence content) {
    List<Block> blocks = new ArrayList<>();
    Spannable spannable = content instanceof Spannable
        ? (Spannable) content : new SpannableStringBuilder(content);
    int start = 0;
    for (int index = 0; index <= content.length(); index++) {
      if (index == content.length() || content.charAt(index) == '\n') {
        blocks.add(blockFrom(spannable, start, index));
        start = index + 1;
      }
    }
    if (blocks.isEmpty()) blocks.add(new Block());
    return blocks;
  }

  private static Block blockFrom(Spannable text, int start, int end) {
    Block block = new Block();
    if (end > start) {
      block.heading = headingAt(text, start, end);
      block.bullet = hasParagraph(text, start, end, BulletSpan.class);
      block.alignment = alignmentAt(text, start, end);
      addRuns(text, start, end, block);
    }
    return block;
  }

  private static void addRuns(Spannable text, int start, int end, Block block) {
    TreeSet<Integer> points = new TreeSet<>();
    points.add(start);
    points.add(end);
    addBoundaries(text, start, end, points, StyleSpan.class);
    addBoundaries(text, start, end, points, UnderlineSpan.class);
    addBoundaries(text, start, end, points, DocxSpans.Color.class);
    List<Integer> ordered = new ArrayList<>(points);
    for (int index = 0; index + 1 < ordered.size(); index++) {
      int from = ordered.get(index);
      int to = ordered.get(index + 1);
      if (from >= to) continue;
      Run run = new Run();
      run.text = text.subSequence(from, to).toString();
      run.bold = coveredByStyle(text, from, to, android.graphics.Typeface.BOLD);
      run.italic = coveredByStyle(text, from, to, android.graphics.Typeface.ITALIC);
      run.underline = coveredBy(text, from, to, UnderlineSpan.class);
      run.color = colorAt(text, from, to);
      Run previous = block.runs.isEmpty() ? null : block.runs.get(block.runs.size() - 1);
      if (previous != null && previous.same(run)) {
        previous.text += run.text;
      } else {
        block.runs.add(run);
      }
    }
  }

  private static <T> void addBoundaries(Spannable text, int start, int end,
      TreeSet<Integer> points, Class<T> type) {
    for (T span : text.getSpans(start, end, type)) {
      int spanStart = Math.max(start, text.getSpanStart(span));
      int spanEnd = Math.min(end, text.getSpanEnd(span));
      if (spanEnd > spanStart) {
        points.add(spanStart);
        points.add(spanEnd);
      }
    }
  }

  private static int headingAt(Spannable text, int start, int end) {
    int level = 0;
    for (DocxSpans.Heading span : text.getSpans(start, end, DocxSpans.Heading.class)) {
      if (text.getSpanStart(span) < end && text.getSpanEnd(span) > start) {
        level = level == 0 ? span.level : Math.min(level, span.level);
      }
    }
    return level;
  }

  private static <T> boolean hasParagraph(Spannable text, int start, int end, Class<T> type) {
    for (T span : text.getSpans(start, end, type)) {
      if (text.getSpanStart(span) < end && text.getSpanEnd(span) > start) return true;
    }
    return false;
  }

  private static String alignmentAt(Spannable text, int start, int end) {
    for (DocxSpans.Justify span : text.getSpans(start, end, DocxSpans.Justify.class)) {
      if (text.getSpanStart(span) < end && text.getSpanEnd(span) > start) return "both";
    }
    for (AlignmentSpan span : text.getSpans(start, end, AlignmentSpan.class)) {
      if (text.getSpanStart(span) < end && text.getSpanEnd(span) > start) {
        Layout.Alignment alignment = span.getAlignment();
        return alignment == Layout.Alignment.ALIGN_CENTER ? "center"
            : alignment == Layout.Alignment.ALIGN_OPPOSITE ? "right" : "";
      }
    }
    return "";
  }

  private static boolean coveredByStyle(Spannable text, int start, int end, int style) {
    int covered = start;
    List<int[]> ranges = new ArrayList<>();
    for (StyleSpan span : text.getSpans(start, end, StyleSpan.class)) {
      if ((span.getStyle() & style) == 0) continue;
      int from = text.getSpanStart(span);
      int to = text.getSpanEnd(span);
      if (to > start && from < end) ranges.add(new int[] {Math.max(start, from), Math.min(end, to)});
    }
    java.util.Collections.sort(ranges, (left, right) -> Integer.compare(left[0], right[0]));
    for (int[] range : ranges) {
      if (range[0] > covered) break;
      covered = Math.max(covered, range[1]);
    }
    return covered >= end;
  }

  private static <T> boolean coveredBy(Spannable text, int start, int end, Class<T> type) {
    for (T span : text.getSpans(start, end, type)) {
      if (text.getSpanStart(span) <= start && text.getSpanEnd(span) >= end) return true;
    }
    return false;
  }

  private static int colorAt(Spannable text, int start, int end) {
    for (DocxSpans.Color span : text.getSpans(start, end, DocxSpans.Color.class)) {
      if (text.getSpanStart(span) <= start && text.getSpanEnd(span) >= end) return span.color;
    }
    return -1;
  }

  // ------------------------------------------------------------------ XML helpers

  private static Element first(Element parent, String localName) {
    for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
      if (node instanceof Element && localName.equals(local((Element) node))) return (Element) node;
    }
    return null;
  }

  private static String local(Element element) {
    String name = element.getLocalName();
    if (name != null) return name;
    name = element.getNodeName();
    int colon = name.indexOf(':');
    return colon < 0 ? name : name.substring(colon + 1);
  }

  private static String value(Element element) {
    String value = element.getAttributeNS(NS_W, "val");
    if (value == null || value.isEmpty()) value = element.getAttribute("w:val");
    if (value == null || value.isEmpty()) value = element.getAttribute("val");
    return value == null ? "" : value;
  }

  private static boolean flag(Element element) {
    if (element == null) return false;
    String value = value(element).toLowerCase(Locale.US);
    return !("0".equals(value) || "false".equals(value) || "off".equals(value));
  }

  private static int headingFor(String style) {
    String value = style == null ? "" : style.trim().toLowerCase(Locale.US);
    if (value.startsWith("heading")) {
      String digits = value.replaceAll("[^0-9]", "");
      if (!digits.isEmpty()) return Math.max(1, Math.min(3, Integer.parseInt(digits)));
    }
    if ("title".equals(value)) return 1;
    if ("subtitle".equals(value)) return 2;
    if (value.matches(".*(?:heading|titre|berschrift)[ _-]?[1-3].*")) {
      int digit = value.charAt(value.length() - 1) - '0';
      if (digit >= 1 && digit <= 3) return digit;
    }
    return 0;
  }

  private static int parseColor(String value) {
    if (value == null || value.isEmpty() || "auto".equalsIgnoreCase(value)) return -1;
    String hex = value.startsWith("#") ? value.substring(1) : value;
    if (hex.length() == 8 && hex.substring(0, 2).equalsIgnoreCase("ff")) hex = hex.substring(2);
    if (hex.length() != 6) return -1;
    try {
      return 0xff000000 | Integer.parseInt(hex, 16);
    } catch (NumberFormatException error) {
      return -1;
    }
  }

  private static int number(String value, int fallback) {
    try {
      return Integer.parseInt(value.trim());
    } catch (Exception error) {
      return fallback;
    }
  }

  private static String serialize(Element element) throws Exception {
    Transformer transformer = TransformerFactory.newInstance().newTransformer();
    transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
    StringWriter out = new StringWriter();
    transformer.transform(new DOMSource(element), new StreamResult(out));
    return out.toString();
  }

  static String escape(String value) {
    StringBuilder out = new StringBuilder(value.length() + 16);
    for (int index = 0; index < value.length(); index++) {
      char character = value.charAt(index);
      switch (character) {
        case '&': out.append("&amp;"); break;
        case '<': out.append("&lt;"); break;
        case '>': out.append("&gt;"); break;
        case '"': out.append("&quot;"); break;
        case '\'': out.append("&apos;"); break;
        default:
          if (character >= 0x20 || character == '\t') out.append(character);
      }
    }
    return out.toString();
  }

  static String utcStamp() {
    SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
    format.setTimeZone(TimeZone.getTimeZone("UTC"));
    return format.format(new Date());
  }
}
