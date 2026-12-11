def log = new File(basedir, 'build.log').text
// A STORED entry whose general purpose flag claims a trailing data descriptor (src/main/resources/
// BOOT-INF/lib/garbage.jar): no zip tool writes this, and GlassBox cannot read it as a nested
// archive. It must be reported as not checked, under its own header, never as a leak.
assert log.contains('GlassBox: artifacts not checked:')
assert log.contains('[GB0603] shop-1.0.0.jar!/BOOT-INF/lib/garbage.jar')
assert !log.contains('GlassBox: opened classes leaked into produced artifacts:')
assert log.contains('BUILD SUCCESS')
true
