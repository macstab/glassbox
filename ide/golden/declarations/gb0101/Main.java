package acme.gb0101;

import com.macstab.glassbox.GlassBox;

enum Color {
  RED;

  @GlassBox("exercised by the test")
  Color() {}
}
