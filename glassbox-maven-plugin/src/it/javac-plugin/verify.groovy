def log = new File(basedir, 'build.log').text
assert log.contains('Color.java:[5,3] [GB0101]')
// javac counts each diagnostic once; the compiler plugin repeats them in its failure summary.
assert log.contains('[INFO] 1 error')
true
