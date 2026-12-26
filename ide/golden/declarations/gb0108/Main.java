package acme.gb0108;

import com.macstab.glassbox.GlassBox;
import com.macstab.glassbox.GlassBoxAudit;

class Main {
  @GlassBox("no audit")
  private int bare() { return 1; }

  @GlassBox("rated, ticket missing")
  @GlassBoxAudit(risk = GlassBoxAudit.LOW)
  private int unticketed() { return 2; }

  @GlassBox("ticket, not rated")
  @GlassBoxAudit(ticket = "PAY-1")
  private int unrated() { return 3; }

  @GlassBox("complete")
  @GlassBoxAudit(risk = GlassBoxAudit.HIGH, ticket = "PAY-2")
  private int complete() { return 4; }
}
