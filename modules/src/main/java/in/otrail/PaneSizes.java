package in.otrail;

/** Transfers space between the two panes adjacent to a divider. */
final class PaneSizes {
  /** Keep the saved split intact while reserving most of the space for typing. */
  static float[] typingShares(float[] saved, int typing) {
    float[] result = saved.clone();
    float others = 0;
    for (int i=0; i<saved.length; i++) if (i!=typing) others+=saved[i];
    result[typing]=Math.max(saved[typing], 3*others);
    return result;
  }

  static void drag(float[] weights, int divider, float left, float right, float delta, float minimum) {
    float floor = Math.min(minimum, (left + right) / 2);
    float next = Math.max(floor, Math.min(left + right - floor, left + delta));
    weights[divider] = next;
    weights[divider + 1] = left + right - next;
  }
}
