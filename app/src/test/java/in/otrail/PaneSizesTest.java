package in.otrail;

import static org.junit.Assert.assertArrayEquals;
import org.junit.Test;

public class PaneSizesTest {
  @Test public void middleDividerOnlyTransfersSpaceBetweenItsNeighbours() {
    float[] sizes={200,260,220};
    PaneSizes.drag(sizes,1,260,220,50,72);
    assertArrayEquals(new float[]{200,310,170},sizes,0);
    PaneSizes.drag(sizes,1,260,220,500,72);
    assertArrayEquals(new float[]{200,408,72},sizes,0);
  }

  @Test public void narrowWindowsKeepBothPanesVisible() {
    float[] sizes={60,60};
    PaneSizes.drag(sizes,0,60,60,-100,72);
    assertArrayEquals(new float[]{60,60},sizes,0);
  }
  @org.junit.Test public void typingTemporarilyPrioritizesEditorInTwoOrThreePanes() {
    float[] saved={2,1,3};
    org.junit.Assert.assertArrayEquals(new float[]{2,15,3},PaneSizes.typingShares(saved,1),0f);
    org.junit.Assert.assertArrayEquals(new float[]{2,1,3},saved,0f);
    org.junit.Assert.assertArrayEquals(new float[]{9,1},PaneSizes.typingShares(new float[]{9,1},0),0f);
  }
}
