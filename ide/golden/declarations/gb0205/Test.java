package acme.gb0205;

import com.macstab.glassbox.api.GlassBoxFor;

class Test {

  static final String NAME = "reset";

  @GlassBoxFor(methods = NAME)
  Main m;
}
