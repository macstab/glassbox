package acme.gb0203;

import com.macstab.glassbox.api.GlassBoxFor;

class Test {

  @GlassBoxFor(reason = "exercised by the test", methods = "nope")
  Main m;
}
