package org.jlab.rec.ahdc.KalmanFilter;

import static org.junit.Assert.*;

import java.util.HashMap;

import org.apache.commons.math3.linear.Array2DRowRealMatrix;
import org.apache.commons.math3.linear.ArrayRealVector;
import org.apache.commons.math3.linear.MatrixUtils;
import org.apache.commons.math3.linear.RealMatrix;
import org.apache.commons.math3.linear.RealVector;
import org.jlab.rec.alert.AlertTier1;
import org.jlab.geom.prim.Point3D;
import org.jlab.rec.ahdc.Hit.Hit;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

public class HitErrorAndHuberUpdateTest {

    // Tier-1 switch on for this class (Huber update under test).
    @BeforeClass
    public static void tier1On() {
        AlertTier1.set(true);
    }

    @AfterClass
    public static void restoreTier1() {
        AlertTier1.set(false);
    }

    private static Hit makeHit(double doca, double rawAdc, double time) {
        return new Hit(1, 1, 1, 1, doca, rawAdc, time);
    }

    private static Hit makeStraightWireHit(double wireX, double wireY, double doca, double sigma) {
        final double variance = sigma * sigma;
        return new Hit(1, 1, 1, 1, doca, 200.0, 10.0) {
            @Override
            public double distance(Point3D point3D) {
                return Math.hypot(point3D.x() - wireX, point3D.y() - wireY);
            }

            @Override
            public RealMatrix getMeasurementNoiseMatrix() {
                return new Array2DRowRealMatrix(new double[][]{{variance}});
            }
        };
    }

    private static KFitter makeFitter(RealVector initState, RealMatrix initCov) {
        Propagator prop = new Propagator(new RungeKutta4(null, 6, new double[]{0.0, 0.0, 50.0}));
        return new KFitter(initState, initCov, prop, new HashMap<>());
    }

    /** Standard (non-robust) Kalman update of a state and covariance by a hit: {state, chi2 increment}. */
    private static RealVector plainUpdate(RealVector state, RealMatrix cov, Hit hit, double[] chi2Out, RealMatrix[] covOut) {
        RealMatrix r = hit.getMeasurementNoiseMatrix();
        RealMatrix h = hit.getProjectionMatrix(state);
        RealVector inn = hit.getInnovationVector(state);
        RealMatrix s = h.multiply(cov).multiply(h.transpose()).add(r);
        RealMatrix sInv = MatrixUtils.inverse(s);
        RealMatrix k = cov.multiply(h.transpose()).multiply(sInv);
        RealMatrix a = MatrixUtils.createRealIdentityMatrix(cov.getRowDimension()).subtract(k.multiply(h));
        covOut[0] = a.multiply(cov.multiply(a.transpose())).add(k.multiply(r.multiply(k.transpose())));
        chi2Out[0] = inn.dotProduct(sInv.operate(inn));
        return state.add(k.operate(inn));
    }

    @Test
    public void hitPoleAndClamp() {
        double refTimeVar = makeHit(1.0, 100.0, 0.0).getMeasurementNoiseMatrix().getEntry(0, 0);
        assertTrue(Double.isFinite(refTimeVar) && refTimeVar > 0.0);

        double[] badTimes = {-37.81, -31.02, -100.0, Double.NaN, Double.NEGATIVE_INFINITY};
        for (double t : badTimes) {
            double v = makeHit(1.0, 100.0, t).getMeasurementNoiseMatrix().getEntry(0, 0);
            assertTrue("variance must be finite and positive for t=" + t, Double.isFinite(v) && v > 0.0);
            assertEquals("negative/non-finite time must clamp to t=0 for t=" + t, refTimeVar, v, 1e-12);
        }

        double refAdcVar = makeHit(1.0, 0.0, 10.0).getMeasurementNoiseMatrix().getEntry(0, 0);
        for (double adc : new double[]{-10.0, Double.NaN}) {
            double v = makeHit(1.0, adc, 10.0).getMeasurementNoiseMatrix().getEntry(0, 0);
            assertTrue("variance must be finite and positive for adc=" + adc, Double.isFinite(v) && v > 0.0);
            assertEquals("negative/non-finite adc must clamp to adc=0 for adc=" + adc, refAdcVar, v, 1e-12);
        }
    }

    @Test
    public void dafWeightScalesVarianceAndMeasurement() {
        Hit h = makeHit(1.0, 100.0, 10.0);
        double v0 = h.getMeasurementNoiseMatrix().getEntry(0, 0);
        assertEquals(1.0, h.getDafWeight(), 1e-12);
        assertEquals(v0, h.getDocaVariance(), 1e-12);

        h.setDafWeights(0.5, 0.25);
        assertEquals(0.75, h.getDafWeight(), 1e-12);
        assertEquals(v0 / 0.75, h.getMeasurementNoiseMatrix().getEntry(0, 0), 1e-12);
        assertEquals(v0, h.getDocaVariance(), 1e-12);

        h.clearDafWeights();
        assertEquals(1.0, h.getDafWeight(), 1e-12);
        assertEquals(v0, h.getMeasurementNoiseMatrix().getEntry(0, 0), 1e-12);
    }

    @Test
    public void huberWeightValues() {
        assertEquals(1.0, KFitter.huberWeight(0.0, 2.5), 1e-12);
        assertEquals(1.0, KFitter.huberWeight(2.5, 2.5), 1e-12);
        assertEquals(0.25, KFitter.huberWeight(10.0, 2.5), 1e-12);
        assertEquals(1e-4, KFitter.huberWeight(1e8, 2.5), 1e-12);
        assertEquals(1.0, KFitter.huberWeight(5.0, 0.0), 1e-12);
        assertEquals(1.0, KFitter.huberWeight(Double.NaN, 2.5), 1e-12);
    }

    @Test
    public void kfitterHuberOutlierInformativePrior() {
        RealVector priorState = new ArrayRealVector(new double[]{30.0, 0.0, 0.0, 0.0, 0.0, 300.0});
        RealMatrix priorCov = MatrixUtils.createRealDiagonalMatrix(
                new double[]{0.05 * 0.05, 0.05 * 0.05, 1.0, 10.0, 10.0, 10.0});
        Hit outlier = makeStraightWireHit(32.0, 0.0, 6.0, 0.25); // 4.0 mm = 16 sigma outlier

        KFitter kfHuber = makeFitter(priorState, priorCov);
        kfHuber.correct(outlier);

        double[] chi2Plain = new double[1];
        RealMatrix[] covPlain = new RealMatrix[1];
        RealVector statePlain = plainUpdate(priorState, priorCov, outlier, chi2Plain, covPlain);

        double shiftHuber = Math.abs(kfHuber.getStateEstimationVector().getEntry(0) - 30.0);
        double shiftPlain = Math.abs(statePlain.getEntry(0) - 30.0);
        assertTrue("Huber should pull less toward outlier (" + shiftHuber + " vs " + shiftPlain + ")",
                shiftHuber < 0.25 * shiftPlain);
        assertTrue(kfHuber.chi2 < chi2Plain[0]);
        assertTrue(kfHuber.getErrorCovarianceMatrix().getEntry(0, 0) > covPlain[0].getEntry(0, 0));
    }

    @Test
    public void kfitterHuberInlierAndWidePrior() {
        RealVector priorState = new ArrayRealVector(new double[]{30.0, 0.0, 0.0, 0.0, 0.0, 300.0});
        double[] chi2Plain = new double[1];
        RealMatrix[] covPlain = new RealMatrix[1];

        // Inlier: innovation = 0.25 mm = 1.0 sigma <= k=2.5
        RealMatrix infoCov = MatrixUtils.createRealDiagonalMatrix(
                new double[]{0.05 * 0.05, 0.05 * 0.05, 1.0, 10.0, 10.0, 10.0});
        Hit inlier = makeStraightWireHit(32.0, 0.0, 2.25, 0.25);
        KFitter kfHuberIn = makeFitter(priorState, infoCov);
        kfHuberIn.correct(inlier);
        RealVector plainIn = plainUpdate(priorState, infoCov, inlier, chi2Plain, covPlain);
        assertEquals(plainIn.getEntry(0), kfHuberIn.getStateEstimationVector().getEntry(0), 1e-9);
        assertEquals(chi2Plain[0], kfHuberIn.chi2, 1e-9);

        // Wide prior: post-update residual is small so w stays 1.0
        RealMatrix wideCov = MatrixUtils.createRealDiagonalMatrix(
                new double[]{100.0, 100.0, 1.0, 10.0, 10.0, 10.0});
        Hit wideHit = makeStraightWireHit(32.0, 0.0, 6.0, 0.25);
        KFitter kfHuberWide = makeFitter(priorState, wideCov);
        kfHuberWide.correct(wideHit);
        RealVector plainWide = plainUpdate(priorState, wideCov, wideHit, chi2Plain, covPlain);
        assertEquals(plainWide.getEntry(0), kfHuberWide.getStateEstimationVector().getEntry(0), 1e-9);
        assertEquals(chi2Plain[0], kfHuberWide.chi2, 1e-9);
    }

    @Test
    public void kfitterHuberSkipsRadialKFHit() {
        RealVector priorState = new ArrayRealVector(new double[]{10.0, 0.0, 5.0, 100.0, 0.0, 200.0});
        RealMatrix priorCov = MatrixUtils.createRealDiagonalMatrix(
                new double[]{0.1, 0.1, 0.1, 10.0, 10.0, 10.0});
        RadialKFHit beamHit = new RadialKFHit(1.0, 0.0, 20.0);
        beamHit.setMeasurementNoise(MatrixUtils.createRealDiagonalMatrix(new double[]{0.09, 0.01, 4.0}));

        KFitter kfHuber = makeFitter(priorState, priorCov);
        kfHuber.correct(beamHit);

        // the standard update of the radial hit is the reference
        RealMatrix r = beamHit.getMeasurementNoiseMatrix();
        RealMatrix h = beamHit.getProjectionMatrix(priorState);
        RealVector inn = beamHit.getInnovationVector(priorState);
        RealMatrix s = h.multiply(priorCov).multiply(h.transpose()).add(r);
        RealMatrix sInv = MatrixUtils.inverse(s);
        RealVector expected = priorState.add(priorCov.multiply(h.transpose()).multiply(sInv).operate(inn));

        for (int i = 0; i < 6; i++) {
            assertEquals(expected.getEntry(i), kfHuber.getStateEstimationVector().getEntry(i), 1e-9);
        }
        assertEquals(inn.dotProduct(sInv.operate(inn)), kfHuber.chi2, 1e-9);
    }
}
