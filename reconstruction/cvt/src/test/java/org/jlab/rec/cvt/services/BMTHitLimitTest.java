package org.jlab.rec.cvt.services;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.jlab.detector.base.DetectorType;
import org.jlab.rec.cvt.Constants;
import org.jlab.rec.cvt.bmt.BMTConstants;
import org.jlab.rec.cvt.bmt.BMTType;
import org.jlab.rec.cvt.hit.Hit;
import org.jlab.rec.cvt.hit.Strip;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class BMTHitLimitTest {

    private static final int CCDB = 1;       // bit 0
    private static final int TIME = 1 << 2;  // bit 2
    private static final int HV1  = 1 << 4;  // bit 4
    private static final int HV2  = 1 << 5;  // bit 5
    private static final int HV3  = 1 << 6;  // bit 6

    private boolean timeCuts;
    private boolean hvCuts;

    @Before
    public void saveCuts() {
        timeCuts = Constants.getInstance().timeCuts;
        hvCuts = Constants.getInstance().bmtHVCuts;
    }

    @After
    public void restoreCuts() {
        Constants.getInstance().timeCuts = timeCuts;
        Constants.getInstance().bmtHVCuts = hvCuts;
    }

    private static void setCuts(boolean time, boolean hv) {
        Constants.getInstance().timeCuts = time;
        Constants.getInstance().bmtHVCuts = hv;
    }

    private static List<Hit> allStatuses() {
        return List.of(hit(0), hit(CCDB), hit(TIME), hit(HV1), hit(HV2), hit(HV3),
                hit(CCDB | TIME), hit(TIME | HV2));
    }

    @Test
    public void bothCutsOn() {
        setCuts(true, true);
        // counted: 0, HV2, HV3
        assertEquals(3, CVTReconstruction.usableHits(allStatuses()));
    }

    @Test
    public void timeCutsOff() {
        setCuts(false, true);
        // counted: 0, TIME, HV2, HV3, TIME|HV2
        assertEquals(5, CVTReconstruction.usableHits(allStatuses()));
    }

    @Test
    public void hvCutsOff() {
        setCuts(true, false);
        // counted: 0, HV1, HV2, HV3
        assertEquals(4, CVTReconstruction.usableHits(allStatuses()));
    }

    @Test
    public void bothCutsOff() {
        setCuts(false, false);
        // counted: everything except the CCDB-flagged hits
        assertEquals(6, CVTReconstruction.usableHits(allStatuses()));
    }

    @Test
    public void rejectedHitsDoNotMoveAnEventAboveTheUsableHitLimit() {
        setCuts(true, true);
        int limit = BMTConstants.MAXBMTHITS;
        var hits = new ArrayList<>(Collections.nCopies(limit, hit(0)));
        hits.add(hit(CCDB));
        hits.add(hit(TIME));
        hits.add(hit(HV1));
        assertEquals(limit, CVTReconstruction.usableHits(hits));

        hits.add(hit(HV2));
        assertEquals(limit + 1, CVTReconstruction.usableHits(hits));
    }

    private static Hit hit(int status) {
        var strip = new Strip(1, 1.0, 0.0);
        strip.setStatus((byte) status);
        return new Hit(DetectorType.BMT, BMTType.C, 1, 1, strip);
    }
}
