package in.otrail;

/** Transfers space between the two panes adjacent to a divider. */
final class PaneSizes {
  static void drag(float[] weights, int divider, float left, float right, float delta, float minimum) {
    float floor = Math.min(minimum, (left + right) / 2);
    float next = Math.max(floor, Math.min(left + right - floor, left + delta));
    weights[divider] = next;
    weights[divider + 1] = left + right - next;
  }
}
