package com.acme;

import com.macstab.glassbox.GlassBox;

public class Calc {
  @GlassBox(value = "pricing rules", until = "") private int state;
}
