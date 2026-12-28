package org.openstreetmap.josm.plugins.virestrom.rural;

/** Request/version gate shared by the Swing controller and workflow regression checks. */
public final class RuralSession {
    public static final class Ticket {
        final long request,revision;
        Ticket(long request,long revision) {this.request=request;this.revision=revision;}
    }
    private long request,revision,planRevision=-1;
    private boolean closed;
    public RuralPlan plan;
    public Ticket begin() { return new Ticket(++request,revision); }
    public boolean current(Ticket t) { return !closed && t.request==request && t.revision==revision; }
    public boolean publish(Ticket t,RuralPlan plan) {
        if(!current(t)) return false;this.plan=plan;planRevision=revision;return true;
    }
    public void invalidate() {revision++;request++;}
    public void reviewChanged() {request++;}
    public boolean canApply() {return !closed && plan!=null && planRevision==revision;}
    public void close() {closed=true;request++;}
    public static RuralPlan copy(RuralPlan plan) {
        java.util.List<RuralPlan.Block> blocks=new java.util.ArrayList<>();
        for(RuralPlan.Block b:plan.blocks) {
            java.util.List<RuralPlan.Candidate> candidates=new java.util.ArrayList<>();for(RuralPlan.Candidate c:b.candidates) candidates.add(c.copy());
            blocks.add(new RuralPlan.Block(b.id,b.boundary,candidates,b.warnings,b.lotOutlines));
        }
        return new RuralPlan(plan.input,plan.settings,blocks,plan.corridors,plan.protectedAreas);
    }
}
