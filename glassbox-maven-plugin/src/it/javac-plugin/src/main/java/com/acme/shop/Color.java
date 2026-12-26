package com.acme.shop;
import com.macstab.glassbox.GlassBox;
enum Color {
  RED;
  @GlassBox("exercised by the integration test") Color() {}
}
