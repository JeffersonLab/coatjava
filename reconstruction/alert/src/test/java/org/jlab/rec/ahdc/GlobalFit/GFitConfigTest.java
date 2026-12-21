package org.jlab.rec.ahdc.GlobalFit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** GFitConfig factories and builders. */
public class GFitConfigTest {

	@Test
	public void stockAndHighRateDiffer() {
		GFitConfig stock = GFitConfig.stockDefault(), high = GFitConfig.highRateDefault(), low = GFitConfig.lowRateDefault();
		assertEquals(2.0, stock.errScale(), 0.0);
		assertTrue(!stock.atofTaper());
		assertEquals(0.0, stock.irlsPullCut(), 0.0);
		assertTrue(!stock.reattachAfterFit());
		assertEquals(1.5, high.errScale(), 0.0);
		assertTrue(high.atofTaper());
		assertTrue(high.irlsPullCut() > 0.0);
		assertTrue(high.reattachAfterFit());
		assertEquals(0.0, low.irlsPullCut(), 0.0);
		assertTrue(!low.reattachAfterFit());
	}

	@Test
	public void regimeSelection() {
		assertEquals(GFitConfig.highRateDefault().errScale(), GFitConfig.forRegime(GFitConfig.Regime.HIGH).errScale(), 0.0);
		assertEquals(GFitConfig.highRateDefault().errScale(), GFitConfig.forRegime(GFitConfig.Regime.AUTO).errScale(), 0.0);
		assertEquals(GFitConfig.lowRateDefault().recRounds(), GFitConfig.forRegime(GFitConfig.Regime.LOW).recRounds());
	}

	@Test
	public void buildersReturnModifiedCopies() {
		GFitConfig a = GFitConfig.stockDefault();
		GFitConfig b = a.withBeam(1.5, -2.5).withZPrior(false).withWallUm(55.0).withAtofTimeHasStartSub(true);
		assertNotSame(a, b);
		assertEquals(0.0, a.beamX(), 0.0);
		assertEquals(0.0, a.beamY(), 0.0);
		assertTrue(a.zOn());
		assertEquals(MaterialStack.WALL_UM, a.wallUm(), 0.0);
		assertEquals(1.5, b.beamX(), 0.0);
		assertEquals(-2.5, b.beamY(), 0.0);
		assertTrue(!b.zOn());
		assertEquals(55.0, b.wallUm(), 0.0);
		assertTrue(b.atofTimeHasStartSub());
		assertTrue(!a.atofTimeHasStartSub());
	}
}
