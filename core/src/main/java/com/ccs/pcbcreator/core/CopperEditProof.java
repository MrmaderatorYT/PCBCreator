package com.ccs.pcbcreator.core;

import java.util.*;

/** Request-local final proof shared by coupled routing and measured length tuning. */
final class CopperEditProof {
    private CopperEditProof() {}

    static ZoneFiller.FillResult prove(Project source, Project candidate, List<Track> changed) {
        PairGeometry.cancel();
        if (ProjectContent.estimatedHeapBytes(source) > 32L * 1024 * 1024
                || ProjectContent.estimatedHeapBytes(candidate) > 32L * 1024 * 1024)
            throw new IllegalArgumentException("Copper edit retained source budget exceeded");
        ProjectValidator.validate(candidate);
        ZoneFiller.FillResult before = ZoneFiller.fill(source);
        if (!before.valid())
            throw new IllegalArgumentException("Source copper fill cannot certify a route");
        Connectivity.PhysicalSnapshot old = Connectivity.physicalSnapshot(source, before);
        PairGeometry.cancel();
        ZoneFiller.FillResult fill = ZoneFiller.fill(candidate);
        if (!fill.valid())
            throw new IllegalArgumentException("Candidate copper fill cannot certify a route");
        for (Track t : changed) {
            PairGeometry.cancel();
            List<Issue> issues = RoutingGuard.validateTrack(candidate, t, fill);
            for (Issue i : issues)
                if (i.isError()) throw new IllegalArgumentException(i.code + ": " + i.message);
        }
        for (CoupledRoute c : candidate.coupledRoutes) PairGeometry.check(candidate, c);
        Connectivity.physicalSnapshot(candidate, fill).requirePreserves(old);
        PairGeometry.cancel();
        return fill;
    }
}
