package acme.gb0207;

import com.macstab.glassbox.api.GlassBoxFor;

class Test {

  @GlassBoxFor(reason = "exercised by the test", fields = "inheritedOnly")
  Main m;
}
