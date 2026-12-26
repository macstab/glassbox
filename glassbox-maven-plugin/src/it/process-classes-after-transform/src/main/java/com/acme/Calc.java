package com.acme;
import com.macstab.glassbox.GlassBox;
public class Calc {
  @GlassBox("tested directly")
  private int twice(int x) { return 2 * x; }
  public int quad(int x) { return twice(twice(x)); }
}
