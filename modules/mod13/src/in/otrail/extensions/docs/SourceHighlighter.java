package in.otrail.extensions.docs;

import android.text.Spannable;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.CharacterStyle;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Lightweight, dependency-free syntax highlighter.
 *
 * <p>It is deliberately a token scanner rather than a parser: it never changes
 * the text, only applies colour spans over a copy of it. Very large files are
 * left uncoloured to keep typing responsive. The colours come from the module
 * palette (lime, cyan, yellow, coral, purple) so code and DOCX chrome match.</p>
 */
final class SourceHighlighter {
  private static final int KEYWORD = 0xff01ff1f;
  private static final int STRING = 0xffe3ff00;
  private static final int COMMENT = 0xff667a8a;
  private static final int NUMBER = 0xff17deee;
  private static final int TAG = 0xffff9a00;
  private static final int ATTRIBUTE = 0xff17deee;
  private static final int FUNCTION = 0xffff7f50;
  private static final int TYPE = 0xffbd00ff;
  private static final int MARKUP = 0xffff00ff;
  private static final int MAX_HIGHLIGHT = 300000;

  private static final Set<String> JAVA = words(
      "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class",
      "const", "continue", "default", "do", "double", "else", "enum", "extends", "final",
      "finally", "float", "for", "goto", "if", "implements", "import", "instanceof", "int",
      "interface", "long", "native", "new", "package", "private", "protected", "public",
      "record", "return", "sealed", "short", "static", "strictfp", "super", "switch",
      "synchronized", "this", "throw", "throws", "transient", "try", "var", "void",
      "volatile", "while", "true", "false", "null", "yield", "permits");
  private static final Set<String> KOTLIN = words(
      "as", "break", "by", "catch", "class", "companion", "const", "continue", "data",
      "do", "else", "enum", "false", "finally", "for", "fun", "if", "in", "init",
      "interface", "internal", "is", "object", "open", "operator", "out", "override",
      "package", "private", "protected", "public", "return", "sealed", "super", "this",
      "throw", "true", "try", "typealias", "val", "var", "when", "where", "while", "null");
  private static final Set<String> PYTHON = words(
      "and", "as", "assert", "async", "await", "break", "class", "continue", "def", "del",
      "elif", "else", "except", "False", "finally", "for", "from", "global", "if", "import",
      "in", "is", "lambda", "None", "nonlocal", "not", "or", "pass", "raise", "return",
      "self", "True", "try", "while", "with", "yield");
  private static final Set<String> JAVASCRIPT = words(
      "async", "await", "break", "case", "catch", "class", "const", "continue", "debugger",
      "default", "delete", "do", "else", "export", "extends", "false", "finally", "for",
      "function", "if", "import", "in", "instanceof", "let", "new", "null", "of", "return",
      "static", "super", "switch", "this", "throw", "true", "try", "typeof", "undefined",
      "var", "void", "while", "with", "yield");
  private static final Set<String> C = words(
      "auto", "bool", "break", "case", "catch", "char", "class", "const", "constexpr",
      "continue", "default", "delete", "do", "double", "else", "enum", "explicit", "extern",
      "false", "float", "for", "friend", "goto", "if", "inline", "int", "long", "namespace",
      "new", "nullptr", "operator", "private", "protected", "public", "register", "return",
      "short", "signed", "sizeof", "static", "struct", "switch", "template", "this", "throw",
      "true", "try", "typedef", "typename", "union", "unsigned", "using", "virtual", "void",
      "volatile", "while");
  private static final Set<String> SHELL = words(
      "alias", "break", "case", "continue", "coproc", "declare", "do", "done", "elif",
      "else", "esac", "eval", "exec", "exit", "export", "fi", "for", "function", "if",
      "in", "local", "readonly", "return", "select", "set", "shift", "source", "test",
      "then", "time", "unset", "until", "while");
  private static final Set<String> SQL = words(
      "add", "all", "alter", "and", "as", "asc", "begin", "between", "by", "case", "check",
      "column", "commit", "constraint", "create", "database", "default", "delete", "desc",
      "distinct", "drop", "else", "end", "exists", "false", "from", "full", "group",
      "having", "in", "index", "inner", "insert", "into", "is", "join", "key", "left",
      "like", "limit", "not", "null", "offset", "on", "or", "order", "outer", "primary",
      "references", "right", "rollback", "select", "set", "table", "then", "true", "union",
      "unique", "update", "values", "view", "when", "where", "with");

  private SourceHighlighter() {}

  static final class Mark extends CharacterStyle {
    final int color;

    Mark(int color) {
      this.color = color;
    }

    @Override public void updateDrawState(TextPaint paint) {
      paint.setColor(color);
    }
  }

  private interface Sink {
    void mark(int start, int end, int color);
  }

  private static final class Rules {
    final String lineComment;
    final boolean blockComment;
    final String quotes;
    final Set<String> keywords;
    final boolean annotations;
    final boolean preprocessor;

    Rules(String lineComment, boolean blockComment, String quotes, Set<String> keywords,
        boolean annotations, boolean preprocessor) {
      this.lineComment = lineComment;
      this.blockComment = blockComment;
      this.quotes = quotes;
      this.keywords = keywords;
      this.annotations = annotations;
      this.preprocessor = preprocessor;
    }
  }

  private static final Rules JAVA_RULES =
      new Rules("//", true, "\"'", JAVA, true, false);
  private static final Rules KOTLIN_RULES =
      new Rules("//", true, "\"'", KOTLIN, true, false);
  private static final Rules PYTHON_RULES =
      new Rules("#", false, "\"'", PYTHON, false, false);
  private static final Rules JS_RULES =
      new Rules("//", true, "\"'`", JAVASCRIPT, false, false);
  private static final Rules C_RULES =
      new Rules("//", true, "\"'", C, false, true);
  private static final Rules SHELL_RULES =
      new Rules("#", false, "\"'", SHELL, false, false);
  private static final Rules SQL_RULES =
      new Rules("--", true, "'\"", SQL, false, false);
  private static final Rules PLAIN_RULES =
      new Rules(null, false, "", java.util.Collections.emptySet(), false, false);

  // ------------------------------------------------------------------ public

  static String[] languages() {
    return new String[] {"AUTO", "JAVA", "KOTLIN", "PYTHON", "JAVASCRIPT", "TYPESCRIPT",
        "JSON", "XML", "C", "SHELL", "SQL", "MARKDOWN", "PLAIN"};
  }

  static String label(String language) {
    if ("XML".equals(language)) return "XML / HTML";
    if ("C".equals(language)) return "C / C++";
    if ("PLAIN".equals(language)) return "Plain text";
    return language;
  }

  static String detect(String name, String head) {
    String lower = name == null ? "" : name.toLowerCase(Locale.US);
    String extension = lower.contains(".")
        ? lower.substring(lower.lastIndexOf('.') + 1) : "";
    if (extension.equals("java")) return "JAVA";
    if (extension.equals("kt") || extension.equals("kts")) return "KOTLIN";
    if (extension.equals("py") || extension.equals("pyw")) return "PYTHON";
    if (extension.equals("js") || extension.equals("mjs") || extension.equals("cjs")) {
      return "JAVASCRIPT";
    }
    if (extension.equals("ts") || extension.equals("tsx")) return "TYPESCRIPT";
    if (extension.equals("json")) return "JSON";
    if (extension.equals("xml") || extension.equals("html") || extension.equals("htm")
        || extension.equals("xhtml") || extension.equals("svg") || extension.equals("css")) {
      return "XML";
    }
    if (extension.equals("c") || extension.equals("h") || extension.equals("cc")
        || extension.equals("cpp") || extension.equals("cxx") || extension.equals("hpp")) {
      return "C";
    }
    if (extension.equals("sh") || extension.equals("bash") || extension.equals("zsh")
        || extension.equals("profile") || extension.equals("rc")) {
      return "SHELL";
    }
    if (extension.equals("sql")) return "SQL";
    if (extension.equals("md") || extension.equals("markdown") || extension.equals("mdown")) {
      return "MARKDOWN";
    }
    if (extension.equals("gradle") || extension.equals("groovy")) return "JAVA";
    if ((head != null && head.startsWith("#!"))) {
      if (head.contains("python")) return "PYTHON";
      if (head.contains("node")) return "JAVASCRIPT";
      if (head.contains("sh") || head.contains("bash") || head.contains("zsh")) return "SHELL";
    }
    return "PLAIN";
  }

  static void apply(Spannable text, String language) {
    Mark[] previous = text.getSpans(0, text.length(), Mark.class);
    for (Mark mark : previous) text.removeSpan(mark);
    if (text.length() == 0 || text.length() > MAX_HIGHLIGHT) return;
    String source = text.toString();
    final Spannable target = text;
    Sink sink = (start, end, color) -> {
      if (start < end) {
        target.setSpan(new Mark(color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      }
    };
    if ("XML".equals(language)) {
      scanXml(source, sink);
    } else if ("MARKDOWN".equals(language)) {
      scanMarkdown(source, sink);
    } else if ("JSON".equals(language)) {
      scanCode(source, jsonRules(), sink);
    } else {
      scanCode(source, rulesFor(language), sink);
    }
  }

  // ------------------------------------------------------------------ code

  private static void scanCode(String source, Rules rules, Sink sink) {
    int index = 0;
    int length = source.length();
    while (index < length) {
      char character = source.charAt(index);
      if (character == '\n' || character == '\r' || character == ' ' || character == '\t') {
        index++;
        continue;
      }
      if (rules.lineComment != null && source.startsWith(rules.lineComment, index)) {
        int end = lineEnd(source, index);
        sink.mark(index, end, COMMENT);
        index = end;
        continue;
      }
      if (rules.blockComment && source.startsWith("/*", index)) {
        int close = source.indexOf("*/", index + 2);
        int end = close < 0 ? length : close + 2;
        sink.mark(index, end, COMMENT);
        index = end;
        continue;
      }
      if (rules.preprocessor && character == '#') {
        int end = lineEnd(source, index);
        sink.mark(index, end, TAG);
        index = end;
        continue;
      }
      if (rules.quotes.indexOf(character) >= 0) {
        int end = stringEnd(source, index, character);
        sink.mark(index, end, STRING);
        index = end;
        continue;
      }
      if (Character.isDigit(character)
          && (index == 0 || !isIdentifier(source.charAt(index - 1)))) {
        int end = numberEnd(source, index);
        sink.mark(index, end, NUMBER);
        index = end;
        continue;
      }
      if (character == '@' && rules.annotations) {
        int end = identifierEnd(source, index + 1);
        if (end > index + 1) {
          sink.mark(index, end, ATTRIBUTE);
          index = end;
          continue;
        }
      }
      if (character == '$' && rules == SHELL_RULES) {
        int end = identifierEnd(source, index + 1);
        sink.mark(index, Math.max(end, index + 1), ATTRIBUTE);
        index = Math.max(end, index + 1);
        continue;
      }
      if (isIdentifierStart(character)) {
        int end = identifierEnd(source, index);
        String word = source.substring(index, end);
        if (rules.keywords.contains(word)) {
          sink.mark(index, end, KEYWORD);
        } else {
          int next = end;
          while (next < length && (source.charAt(next) == ' ' || source.charAt(next) == '\t')) {
            next++;
          }
          if (next < length && source.charAt(next) == '(') {
            sink.mark(index, end, FUNCTION);
          } else if (Character.isUpperCase(word.charAt(0)) && word.length() > 1) {
            sink.mark(index, end, TYPE);
          }
        }
        index = end;
        continue;
      }
      index++;
    }
  }

  private static int stringEnd(String source, int start, char quote) {
    int length = source.length();
    if (start + 2 < length && source.charAt(start + 1) == quote
        && source.charAt(start + 2) == quote) {
      int close = source.indexOf("" + quote + quote + quote, start + 3);
      return close < 0 ? length : close + 3;
    }
    int index = start + 1;
    while (index < length) {
      char character = source.charAt(index);
      if (character == '\\') {
        index += 2;
        continue;
      }
      if (character == quote) return index + 1;
      if (character == '\n' && quote != '`') return index;
      index++;
    }
    return length;
  }

  private static int numberEnd(String source, int start) {
    int index = start;
    while (index < source.length()) {
      char character = source.charAt(index);
      if (Character.isLetterOrDigit(character) || character == '.' || character == '_'
          || character == 'x' || character == 'X') {
        index++;
      } else {
        break;
      }
    }
    return index;
  }

  private static int identifierEnd(String source, int start) {
    int index = start;
    while (index < source.length() && isIdentifier(source.charAt(index))) index++;
    return index;
  }

  private static boolean isIdentifierStart(char character) {
    return Character.isLetter(character) || character == '_' || character == '$';
  }

  private static boolean isIdentifier(char character) {
    return Character.isLetterOrDigit(character) || character == '_' || character == '$';
  }

  // ------------------------------------------------------------------ XML

  private static void scanXml(String source, Sink sink) {
    int index = 0;
    int length = source.length();
    while (index < length) {
      if (source.startsWith("<!--", index)) {
        int close = source.indexOf("-->", index + 4);
        int end = close < 0 ? length : close + 3;
        sink.mark(index, end, COMMENT);
        index = end;
        continue;
      }
      if (source.startsWith("<![CDATA[", index)) {
        int close = source.indexOf("]]>", index + 9);
        int end = close < 0 ? length : close + 3;
        sink.mark(index, end, STRING);
        index = end;
        continue;
      }
      if (source.charAt(index) == '<') {
        int end = tagEnd(source, index);
        if (end <= index) {
          index++;
          continue;
        }
        sink.mark(index, end, TAG);
        int cursor = index + 1;
        while (cursor < end && (source.charAt(cursor) == '/' || source.charAt(cursor) == '!'
            || source.charAt(cursor) == '?' || source.charAt(cursor) == ' ')) {
          cursor++;
        }
        int nameEnd = xmlNameEnd(source, cursor);
        if (nameEnd > cursor) sink.mark(cursor, nameEnd, MARKUP);
        cursor = nameEnd;
        while (cursor < end) {
          char character = source.charAt(cursor);
          if (character == '"' || character == '\'') {
            int close = source.indexOf(character, cursor + 1);
            if (close < 0 || close > end) close = end - 1;
            sink.mark(cursor, close + 1, STRING);
            cursor = close + 1;
            continue;
          }
          if (isIdentifierStart(character)) {
            int attributeEnd = identifierEnd(source, cursor);
            int lookahead = attributeEnd;
            while (lookahead < end && Character.isWhitespace(source.charAt(lookahead))) lookahead++;
            if (lookahead < end && source.charAt(lookahead) == '=') {
              sink.mark(cursor, attributeEnd, ATTRIBUTE);
            }
            cursor = attributeEnd;
            continue;
          }
          cursor++;
        }
        index = end;
        continue;
      }
      if (source.charAt(index) == '&') {
        int close = source.indexOf(';', index + 1);
        if (close > index && close - index < 12) {
          sink.mark(index, close + 1, ATTRIBUTE);
          index = close + 1;
          continue;
        }
      }
      index++;
    }
  }

  private static int xmlNameEnd(String source, int start) {
    int index = start;
    while (index < source.length()) {
      char character = source.charAt(index);
      if (Character.isLetterOrDigit(character) || character == '_' || character == '-'
          || character == ':' || character == '.') {
        index++;
      } else {
        break;
      }
    }
    return index;
  }

  private static int tagEnd(String source, int start) {
    boolean single = false;
    boolean doubleQuote = false;
    for (int index = start + 1; index < source.length(); index++) {
      char character = source.charAt(index);
      if (character == '\'' && !doubleQuote) single = !single;
      else if (character == '"' && !single) doubleQuote = !doubleQuote;
      else if (character == '>' && !single && !doubleQuote) return index + 1;
      else if (character == '\n' && !single && !doubleQuote) return index;
    }
    return source.length();
  }

  // ------------------------------------------------------------------ markdown

  private static void scanMarkdown(String source, Sink sink) {
    int index = 0;
    boolean fenced = false;
    while (index < source.length()) {
      int end = lineEnd(source, index);
      String line = source.substring(index, end);
      String trimmed = line.trim();
      if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
        sink.mark(index, end, COMMENT);
        fenced = !fenced;
        index = end + 1;
        continue;
      }
      if (fenced) {
        sink.mark(index, end, COMMENT);
      } else {
        int leading = 0;
        while (leading < line.length() && Character.isWhitespace(line.charAt(leading))) leading++;
        if (trimmed.startsWith("#")) {
          sink.mark(index, end, KEYWORD);
        } else if (trimmed.startsWith(">")) {
          sink.mark(index + leading, end, COMMENT);
        } else if (trimmed.startsWith("- ") || trimmed.startsWith("* ")
            || trimmed.startsWith("+ ") || trimmed.matches("[0-9]+\\.\\s.*")) {
          sink.mark(index + leading, Math.min(end, index + leading + 2), TAG);
        }
        scanInline(source, index, end, sink);
      }
      index = end + 1;
    }
  }

  private static void scanInline(String source, int start, int end, Sink sink) {
    int index = start;
    while (index < end) {
      char character = source.charAt(index);
      if (character == '`') {
        int close = source.indexOf('`', index + 1);
        if (close > index && close < end) {
          sink.mark(index, close + 1, STRING);
          index = close + 1;
          continue;
        }
      }
      if (character == '*' || character == '_') {
        int run = index;
        while (run < end && source.charAt(run) == character) run++;
        int close = source.indexOf(source.substring(index, run), run);
        if (close > run && close < end) {
          sink.mark(index, run, MARKUP);
          sink.mark(close, close + (run - index), MARKUP);
          index = close + (run - index);
          continue;
        }
      }
      if (character == '[') {
        int close = source.indexOf("](", index + 1);
        if (close > index && close < end) {
          int paren = source.indexOf(')', close + 2);
          if (paren > close && paren < end) {
            sink.mark(index, close + 2, ATTRIBUTE);
            sink.mark(paren, paren + 1, ATTRIBUTE);
            index = paren + 1;
            continue;
          }
        }
      }
      index++;
    }
  }

  // ------------------------------------------------------------------ helpers

  private static Rules rulesFor(String language) {
    if ("JAVA".equals(language)) return JAVA_RULES;
    if ("KOTLIN".equals(language)) return KOTLIN_RULES;
    if ("PYTHON".equals(language)) return PYTHON_RULES;
    if ("JAVASCRIPT".equals(language) || "TYPESCRIPT".equals(language)) return JS_RULES;
    if ("C".equals(language)) return C_RULES;
    if ("SHELL".equals(language)) return SHELL_RULES;
    if ("SQL".equals(language)) return SQL_RULES;
    return PLAIN_RULES;
  }

  private static Rules jsonRules() {
    return new Rules(null, false, "\"", words("true", "false", "null"), false, false);
  }

  private static int lineEnd(String source, int start) {
    int end = source.indexOf('\n', start);
    return end < 0 ? source.length() : end;
  }

  private static Set<String> words(String... values) {
    return new HashSet<>(Arrays.asList(values));
  }
}
