package acme.gb0103;

import com.macstab.glassbox.GlassBox;

class Main {

  @GlassBox(visibility = "bogus")
  private int value;
}
