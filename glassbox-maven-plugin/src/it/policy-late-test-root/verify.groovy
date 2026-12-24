import groovy.json.JsonSlurper
import java.security.MessageDigest

def log = new File(basedir, 'build.log').text
assert log.contains('Tests run: 2, Failures: 0, Errors: 0, Skipped: 0')
def policyFile = new File(basedir, 'target/glassbox/policy.json')
def policy = new JsonSlurper().parse(policyFile)
assert policy.testSourceRoots.contains('src/it/java') : "testSourceRoots: ${policy.testSourceRoots}"
assert policy.testSourceRoots.contains('src/test/java') : "testSourceRoots: ${policy.testSourceRoots}"

// The records of what the opened classes and the library copies were made from name the policy as
// it is now: the IDEs do not take them for stale because the test roots were added to it.
// The opened classes' record digests the policy, a zero byte and the project version; the library
// copies' record the policy alone.
def sha = { byte[] b -> MessageDigest.getInstance('SHA-256').digest(b).encodeHex().toString() }
def version = new File(basedir, 'target/glassbox/project.version')
def withVersion = new ByteArrayOutputStream()
withVersion.write(policyFile.bytes)
if (version.length() > 0) {
  withVersion.write(0)
  withVersion.write(version.bytes)
}
def expected = [
  'target/glassbox/opened-classes.location': sha(withVersion.toByteArray()),
  'target/glassbox/libraries/test.fingerprint': sha(policyFile.bytes),
]
expected.each { path, digest ->
  def recorded = new File(basedir, path).readLines().find { it.startsWith('policy=') }
  assert recorded == "policy=${digest}" : "${path}: ${recorded}, expected: ${digest}"
}
true
