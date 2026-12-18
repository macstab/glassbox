// compile is skipped, so the output directory holds a class only because this puts it there.
def classes = new File(basedir, 'a/target/classes')
classes.mkdirs()
def javac = javax.tools.ToolProvider.systemJavaCompiler
assert javac.run(null, null, null, '-d', classes.path,
    new File(basedir, 'a/src/main/java/com/acme/A.java').path) == 0
true
