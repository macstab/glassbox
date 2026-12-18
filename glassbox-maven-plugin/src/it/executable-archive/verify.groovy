def log = new File(basedir, 'build.log').text
// The main jar and the executable jar (a launch script before the zip data, no PK header at the
// start) were both read; counting only files that start with a zip signature said 1.
assert log.contains('GlassBox: verified 2 archive(s)')
assert !log.contains('artifacts not checked')
true
