package in.otrail.extensions.docs;

import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.style.CharacterStyle;
import android.text.style.MetricAffectingSpan;
import android.text.style.ParagraphStyle;

/**
 * Spans that describe Word formatting inside the editor.
 *
 * <p>Syntax highlighting uses {@link SourceHighlighter.Mark} instead of a plain
 * foreground-colour span, so document colour and code colour never blur together
 * when the module serialises a document back to DOCX.</p>
 */
final class DocxSpans {
  private DocxSpans() {}

  /** A heading level (1-3) that scales and bolds the whole paragraph while editing. */
  static final class Heading extends MetricAffectingSpan implements ParagraphStyle {
    final int level;
    final float baseSizePx;

    Heading(int level, float baseSizePx) {
      this.level = level;
      this.baseSizePx = baseSizePx;
    }

    float factor() {
      return level <= 1 ? 1.55f : level == 2 ? 1.3f : 1.12f;
    }

    @Override public void updateDrawState(TextPaint paint) {
      paint.setTextSize(baseSizePx * factor());
      paint.setTypeface(Typeface.create(paint.getTypeface(), Typeface.BOLD));
    }

    @Override public void updateMeasureState(TextPaint paint) {
      updateDrawState(paint);
    }
  }

  /** Marker for justified paragraphs, which need no visual span of their own. */
  static final class Justify implements ParagraphStyle {}

  /** A run colour preserved from the source document and written back untouched. */
  static final class Color extends CharacterStyle {
    final int color;

    Color(int color) {
      this.color = color;
    }

    @Override public void updateDrawState(TextPaint paint) {
      paint.setColor(color);
    }
  }
}
