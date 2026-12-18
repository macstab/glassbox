def log = new File(basedir, 'build.log').text
assert log.contains('GlassBox: Maven 4 concurrent builder: leak check bound to after:package')
assert log.contains('[GB0601] shop-1.0.0-leaky.jar!/com/acme/shop/PriceCalculator.class')
assert log.contains('BUILD FAILURE')
// Nothing of the project reached the local repository.
def version = new File(localRepositoryPath, ['com', 'acme', 'concleak', 'shop', '1.0.0'].join(File.separator))
assert !new File(version, 'shop-1.0.0.jar').exists()
assert !new File(version, 'shop-1.0.0-leaky.jar').exists()
true
