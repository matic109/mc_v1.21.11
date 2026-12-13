import fr.neatmonster.nocheatplus.checks.moving.velocity.WireVelocity;

/** Captured vanilla counterexamples plus invalid movement contrasts. */
public final class WireVelocityCheck {
    public static void main(String[] args) {
        double decoded = WireVelocity.decode(0, .009999999776482582, 0)[1];
        require(Math.abs(decoded - .010010376609900451) < 1e-15, "small SET wire decode");
        double next = WireVelocity.hiddenAirStep(decoded);
        require(Math.abs(next - -.06858983225724558) < 1e-12, "hidden small SET followed by gravity");
        double threshold = WireVelocity.decode(-.055495395989577985, .0030162615090425808, .3961316268518982)[1];
        require(Math.abs(threshold - .002990905206616601) < 1e-15 && threshold < .003, "decoded negligible cutoff");
        require(Math.abs(WireVelocity.hiddenAirStep(0) - -.07840000152587834) < 1e-12, "correction air friction");
        require(Math.abs(next - .2) > .1, "upward invalid movement differs from the exact prediction");
        require(Math.abs(next - -.2) > .1, "excessive descent differs from the exact prediction");
        try {
            Class<?> entry = Class.forName("fr.neatmonster.nocheatplus.checks.moving.velocity.SimpleEntry");
            Class<?> pending = Class.forName("fr.neatmonster.nocheatplus.checks.moving.velocity.VelocityApplicator$PendingApplication");
            Class<?> horizontal = Class.forName("fr.neatmonster.nocheatplus.checks.moving.velocity.PairEntry");
            var constructor = pending.getDeclaredConstructor(entry, horizontal, boolean.class, java.util.List.class, java.util.List.class);
            constructor.setAccessible(true);
            var vertical = entry.getConstructor(int.class, double.class, long.class, int.class).newInstance(10, decoded, 0L, 20);
            Object application = constructor.newInstance(vertical, null, false, java.util.List.of(vertical), java.util.List.of());
            var applicator = Class.forName("fr.neatmonster.nocheatplus.checks.moving.velocity.VelocityApplicator");
            var hidden = applicator.getMethod("hiddenAirAfterSmallSet", pending, int.class);
            Object advanced = hidden.invoke(null, application, 11);
            Object advancedVertical = pending.getField("vertical").get(advanced);
            require(Math.abs(entry.getField("value").getDouble(advancedVertical) - next) < 1e-15,
                    "actual candidate applicator computes the captured hidden air step");
            require(hidden.invoke(null, application, 14) == null, "old queued SET cannot seed a hidden step");
            require(hidden.invoke(null, application, 9) == null, "future queued SET cannot seed a hidden step");
            Object additive = constructor.newInstance(vertical, null, true, java.util.List.of(vertical), java.util.List.of());
            require(hidden.invoke(null, additive, 11) == null, "additive entry cannot use the SET-only branch");
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("Candidate applicator verification failed", failure);
        }
        System.out.println("PASS: ten codec/air-motion/applicator assertions; full SurvivalFly integration remains separate");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
