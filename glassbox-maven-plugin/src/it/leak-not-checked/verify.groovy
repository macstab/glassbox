def log = new File(basedir, 'build.log').text
// A STORED entry whose general purpose flag claims a trailing data descriptor (src/main/resources/
// BOOT-INF/lib/garbage.jar): no zip tool writes this, and GlassBox cannot read it as a nested
// archive. It must be reported as not checked, under its own header, never as a leak.
assert log.contains('GlassBox: artifacts not checked:')
assert log.contains('[GB0603] shop-1.0.0.jar!/BOOT-INF/lib/garbage.jar')
// The leaky classifier jar is the opened classes themselves: a real leak (GB0601), failing the
// build. It must not hide the not-checked report above: both are in the same thrown message.
assert log.contains('GlassBox: opened classes leaked into produced artifacts:')
assert log.contains('[GB0601] shop-1.0.0-leaky.jar!/com/acme/shop/PriceCalculator.class')
assert log.contains('BUILD FAILURE')
true
