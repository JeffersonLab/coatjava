package org.jlab.rec.alert.TrackFinding.pass2;

import java.util.List;

import org.jlab.geom.prim.Line3D;
import org.jlab.rec.ahdc.Hit.Hit;

/** Wire model of the reconstruction: the wire line of each hit ({@link Hit#getLine()}), interpolated at z. */
public final class GeometryWireModel implements WireModel {

    private static final int[] LAYER_ID = {11, 21, 22, 31, 32, 41, 42, 51};

    private final int[] layer;
    private final double[] x0, y0, z0, dx, dy, dz, radius, base, slope;

    public GeometryWireModel(List<Hit> hits) {
        int n = hits.size();
        layer = new int[n]; x0 = new double[n]; y0 = new double[n]; z0 = new double[n];
        dx = new double[n]; dy = new double[n]; dz = new double[n]; radius = new double[n]; base = new double[n]; slope = new double[n];
        double[] p = new double[2];
        for (int h = 0; h < n; h++) {
            Hit hit = hits.get(h);
            layer[h] = layerIndex(10 * hit.getSuperLayerId() + hit.getLayerId());
            Line3D l = hit.getLine();
            x0[h] = l.origin().x(); y0[h] = l.origin().y(); z0[h] = l.origin().z();
            dx[h] = l.end().x() - x0[h]; dy[h] = l.end().y() - y0[h]; dz[h] = l.end().z() - z0[h];
            at(h, 0.0, p);
            radius[h] = p[0];
            base[h] = p[1];
            slope[h] = Pass2Engine.wrap(Math.atan2(l.end().y(), l.end().x()) - Math.atan2(y0[h], x0[h])) / dz[h];
        }
    }

    /** layer index 0-7 of layer id 10 * superlayer + layer, -1 if unknown. */
    public static int layerIndex(int id) {
        for (int i = 0; i < LAYER_ID.length; i++) if (LAYER_ID[i] == id) return i;
        return -1;
    }

    @Override public int layer(int h) { return layer[h]; }
    @Override public double radius(int h) { return radius[h]; }
    @Override public double base(int h) { return base[h]; }
    @Override public double slope(int h) { return slope[h]; }

    @Override
    public void at(int h, double z, double[] out) {
        double u = (z - z0[h]) / dz[h];
        double x = x0[h] + u * dx[h], y = y0[h] + u * dy[h];
        out[0] = Math.hypot(x, y);
        out[1] = Math.atan2(y, x);
    }
}
