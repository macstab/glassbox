package com.acme.inventory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * A whitebox test of a modular project. It runs on the class path (Gradle's default for test
 * source sets without module-info), so it can use opened members of exported and internal
 * packages alike.
 */
class InventoryTest {
  @Test
  void opensMembersOfExportedAndInternalPackages() {
    Inventory inventory = new Inventory();
    inventory.add("A-1", 2);

    assertTrue(inventory.available("A-1"));
    assertEquals(2, inventory.stock.levels.get("A-1"));
  }
}
