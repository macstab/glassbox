/** An inventory module; only com.acme.inventory is exported. */
module com.acme.inventory {
  exports com.acme.inventory;

  requires static com.macstab.glassbox.annotation;
}
