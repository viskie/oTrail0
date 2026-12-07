package in.otrail;

import org.junit.Test;
import static org.junit.Assert.*;

public class ModuleAppearanceTest {
  @Test public void purpleModulesFollowBaseControls(){
    for(String id:new String[]{"mod3","mod11","mod13"}) assertTrue(ModuleAppearance.purpleModule(id));
    for(String id:new String[]{"mod1","mod4","mod8"}) assertFalse(ModuleAppearance.purpleModule(id));
  }
  @Test public void keyboardAndStudioRetainTheirOwnAppearance() {
    for (String id : new String[]{"mod1","mod4"}) assertFalse(ModuleAppearance.applies(id));
    for (String id : new String[]{"mod2","mod3","mod5","mod6","mod7","mod8","mod9","mod10","mod11","mod12","mod13"})
      assertTrue(ModuleAppearance.applies(id));
  }
}
