package acme.gb0103;

import com.macstab.glassbox.GlassBox;

class Main {

  @GlassBox(value = "exercised by the test", visibility = "bogus")
  private int value;
}
