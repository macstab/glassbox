import java.util.zip.ZipFile

// The jar was repackaged: the Spring Boot layout is there, and the application's own dependency in
// BOOT-INF/lib. The GlassBox jars the plugin puts on the compile classpath are not: they carry
// Spring-Boot-Jar-Type: annotation-processor, which the repackager leaves out, so glassbox:verify
// does not find the engine in the main code (GB0212).
def log = new File(basedir, 'build.log').text
assert log.contains(':repackage (default) @ shop')
assert log.contains('GlassBox: verified')
assert !log.contains('GB0212')
def jar = new ZipFile(new File(basedir, 'target/shop-1.0.0.jar'))
try {
  def libs = jar.entries().findAll { it.name.startsWith('BOOT-INF/lib/') && !it.directory }.collect { it.name }
  assert libs.any { it.contains('commons-lang3') }: libs
  assert !libs.any { it.contains('glassbox') }: libs
} finally {
  jar.close()
}
true
