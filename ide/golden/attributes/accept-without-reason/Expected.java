package com.acme;

import com.macstab.glassbox.GlassBox;

public class Calc {
  @GlassBox(accept = GlassBox.OVERRIDE, value = "") private int twice(int value) { return 2 * value; }
}
