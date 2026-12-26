def log = new File(basedir, 'build.log').text
assert log.contains('[WARNING] GlassBox: additionalArtifacts entry does not exist as a file')
assert log.contains('shop-dist-TYPO.zip')
assert log.contains('BUILD SUCCESS')
true
