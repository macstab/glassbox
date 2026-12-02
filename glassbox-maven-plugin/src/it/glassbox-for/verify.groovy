import java.util.zip.ZipFile

def log = new File(basedir, 'build.log').text
assert log.contains('Tests run: 4, Failures: 0, Errors: 0, Skipped: 0')
assert log.contains('1 @GlassBoxFor declaration(s)') || log.contains('2 @GlassBoxFor declaration(s)')

// The sdk jar is the compiler output, unchanged.
def classes = new File(basedir, 'sdk/target/classes')
def jar = new ZipFile(new File(basedir, 'sdk/target/sdk-1.0.0.jar'))
jar.entries().each { entry ->
    if (entry.name.endsWith('.class')) {
        assert jar.getInputStream(entry).bytes == new File(classes, entry.name).bytes : entry.name
    }
}
// The opened copy lives below the app's build directory only.
def report = new File(basedir, 'app/target/glassbox/libraries.json').text
assert report.contains('com.acme.sdk.Client.reset()')
assert report.contains('@GlassBoxFor in com.acme.app.ClientTest')
assert new File(basedir, 'app/target/glassbox/access/opened-test.json').text.contains('"testClass": "com.acme.app.ClientTest"')
true
