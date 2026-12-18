def log = new File(basedir, 'build.log').text
assert log.contains('[GB0601] shop-transform-only-1.0.0-leaky.jar!/com/acme/shop/PriceCalculator.class')
assert log.contains('GlassBox-opened version')
true
