package in.otrail;

import org.junit.Test;
import static org.junit.Assert.*;

public class ModuleAppearanceTest {
  @Test public void shellKeyboardAndStudioRetainTheirOwnAppearance() {
    for (String id : new String[]{"mod1","mod3","mod4"}) assertFalse(ModuleAppearance.applies(id));
    for (String id : new String[]{"mod2","mod5","mod6","mod7","mod8","mod9","mod10","mod11","mod12","mod13"})
      assertTrue(ModuleAppearance.applies(id));
  }
}
