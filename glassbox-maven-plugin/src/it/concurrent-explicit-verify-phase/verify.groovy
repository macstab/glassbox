def log = new File(basedir, 'build.log').text
// maven-invoker-plugin appends every run of this IT to one shared build.log (see verify-phase-none).
def runs = log.split(java.util.regex.Pattern.quote('[INFO] Scanning for projects...'))
assert runs.length == 3 : "expected 2 Maven invocations, found ${runs.length - 1}"
// Run 1: refused at project read, with the reason and the way out.
assert runs[1].contains('glassbox:verify execution leak-check is bound to phase verify')
assert runs[1].contains('concurrent builder')
assert runs[1].contains('after:package')
assert runs[1].contains('-b concurrent')
assert !runs[1].contains('jar:3.5.1:jar (')
// Run 2: the default builder runs it in phase verify, as always.
assert runs[2].contains('GlassBox: verified 2 archive(s)')
assert !runs[2].contains('leak check bound to after:package')
assert runs[2].contains('BUILD SUCCESS')
true
