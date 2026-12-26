package com.acme.shop;

import com.macstab.glassbox.GlassBox;

public class Calc {

  @GlassBox("exercised by the integration test")
  private int secret() {
    return 40 + 2;
  }
}
