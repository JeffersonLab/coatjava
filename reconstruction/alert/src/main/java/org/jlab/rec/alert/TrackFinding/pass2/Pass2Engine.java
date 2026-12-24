package org.jlab.rec.alert.TrackFinding.pass2;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.apache.commons.math3.linear.Array2DRowRealMatrix;
import org.apache.commons.math3.linear.ArrayRealVector;
import org.apache.commons.math3.linear.SingularValueDecomposition;

/**
 * Second-pass AHDC track finder: a beamline-constrained, z-aware helix search over the hits the GNN left, with two
 * seed sources and a hit-disjoint arbiter.
 *
 * <p>Model: phi(R) = phi0 + asin(kappa R / 2); a stereo wire is sampled at z = vz + t s(R) with
 * s = 2 asin(kappa R / 2) / kappa; the hit residual is |azimuthal distance to the wire| - doca. With kappa &gt; 0 this is a track
 * that turns counterclockwise seen from +z, as positive particles do for a solenoid field along -z; for the other field
 * direction the event is reflected in the x-z plane first.
 * Seed S: one road per in-time ATOF cluster, with the forward electron's vz as prior (events with an electron only).
 * Seed A: AHDC only, full azimuth, t scanned. Arbiter: S candidates by final chi2/ndf, then A on the remaining hits;
 * a candidate sharing hits with an accepted one loses them and is refitted, kept only if it still passes.</p>
 *
 * <p>Stateless apart from its constants: one instance may serve several threads.</p>
 */
public final class Pass2Engine {

    static final double TWO_PI = 2 * Math.PI, FOUR_PI = 4 * Math.PI;
    /** Gauss-Newton step limit on kappa, convergence threshold on the kappa step. */
    private static final double DK_MAX = 5e-4, DK_CONV = 1e-7;

    private final Pass2Config cfg = new Pass2Config();

    /** Result of one event: accepted candidates in order of acceptance and every candidate built. */
    public record Result(List<Pass2Candidate> accepted, List<Pass2Candidate> all) {}

    /** Per-event hit data. */
    private static final class Ev {
        final WireModel wm;
        final int n;
        final int[] L;
        /** base is the wire azimuth at z = 0 seen from the beam, first order in |beam| / R; only the grid score uses it. */
        final double[] R, base, sl, doca;
        final EventContext ctx;

        Ev(WireModel wm, double[] doca, EventContext ctx) {
            this.wm = wm; this.ctx = ctx; n = doca.length; this.doca = doca;
            L = new int[n]; R = new double[n]; base = new double[n]; sl = new double[n];
            for (int h = 0; h < n; h++) {
                L[h] = wm.layer(h); R[h] = wm.radius(h); sl[h] = wm.slope(h);
                double b0 = wm.base(h);
                base[h] = b0 - (-ctx.beamX() * Math.sin(b0) + ctx.beamY() * Math.cos(b0)) / R[h];
            }
        }

        int[][] byLayer(boolean[] mask) {
            int[][] out = new int[8][];
            int[] cnt = new int[8];
            for (int h = 0; h < n; h++) if (mask[h]) cnt[L[h]]++;
            for (int l = 0; l < 8; l++) out[l] = new int[cnt[l]];
            Arrays.fill(cnt, 0);
            for (int h = 0; h < n; h++) if (mask[h]) out[L[h]][cnt[L[h]]++] = h;
            return out;
        }

        int nlay(int[] h) {
            boolean[] s = new boolean[8];
            int c = 0;
            for (int i : h) if (!s[L[i]]) { s[L[i]] = true; c++; }
            return c;
        }
    }

    /**
     * Arbitrated chain on one event.
     *
     * @param wm wire model of the event's hits (layer index 0-7 for every available hit)
     * @param doca doca (mm) per hit
     * @param avail hits the engine may use (not on a GNN track)
     * @return the candidates; their phi0 is that of the reflected event when {@code ctx.clockwise()}
     */
    public Result runChain(WireModel wm, double[] doca, boolean[] avail, EventContext ctx) {
        if (ctx.clockwise()) return runChain(wm.mirrored(), doca, avail, ctx.mirrored());
        Ev E = new Ev(wm, doca, ctx);
        boolean[] used = new boolean[E.n];
        for (int h = 0; h < E.n; h++) used[h] = !avail[h];
        List<Pass2Candidate> acc = new ArrayList<>(), all = new ArrayList<>();
        List<Pass2Candidate> cs = findS(E, avail);
        for (Pass2Candidate c : cs) finalizeCand(E, c);
        cs.sort((a, b) -> {   // stable: status ok first, then final chi2/ndf (none = +inf)
            int sa = "ok".equals(a.status) ? 0 : 1, sb = "ok".equals(b.status) ? 0 : 1;
            if (sa != sb) return Integer.compare(sa, sb);
            return Double.compare(sortChi2(a), sortChi2(b));
        });
        for (Pass2Candidate c : cs) {
            all.add(c);
            if ("ok".equals(c.status)) { c.status = null; offer(E, c, used, acc); }
        }
        boolean[] free = new boolean[E.n];
        for (int h = 0; h < E.n; h++) free[h] = !used[h];
        for (Pass2Candidate c : findA(E, free)) { all.add(c); offer(E, c, used, acc); }
        return new Result(acc, all);
    }

    private static double sortChi2(Pass2Candidate c) {
        return c.thFit == null && Double.isNaN(c.chi2nFit) ? Double.POSITIVE_INFINITY : c.chi2nFit;
    }

    private void offer(Ev E, Pass2Candidate c, boolean[] used, List<Pass2Candidate> acc) {
        int ns = 0;
        for (int h : c.hits) if (used[h]) ns++;
        if (ns > 0) {
            int[] keep = new int[c.hits.length - ns];
            int k = 0;
            for (int h : c.hits) if (!used[h]) keep[k++] = h;
            c.hits = keep; c.nlay = E.nlay(keep); c.shared = ns;
            if (keep.length < 3) { c.status = "shared"; return; }
        }
        if (finalizeCand(E, c)) {
            acc.add(c);
            for (int h : c.hits) used[h] = true;
        }
    }

    private boolean passes(Pass2Candidate c) {
        int ml = c.seed == 'A' ? cfg.minlayA : cfg.minlay;
        return c.hits.length >= cfg.minhits && c.nlay >= ml && c.chi2n < cfg.chi2nMax;
    }

    /** Applies the final fit to a candidate (in place); true if it is accepted. */
    private boolean finalizeCand(Ev E, Pass2Candidate c) {
        if (!passes(c)) { c.status = "cand"; return false; }
        finalFit(E, c);
        return "ok".equals(c.status);
    }

    /**
     * Helix fit through the beamline on a fixed hit set, with the search priors (the S seed's ATOF term is not used).
     * chi2/ndf = (hit chi2 + prior chi2) / (nhits + npriors - 4).
     */
    private void finalFit(Ev E, Pass2Candidate c) {
        int[] h = c.hits;
        if (h.length < cfg.ffMinhits || E.nlay(h) < cfg.ffMinlay) { c.thFit = c.th; c.chi2nFit = Double.POSITIVE_INFINITY; c.status = "nhits"; return; }
        int ndf = Math.max(h.length + c.prior.length - 4, 1);
        double[] th0 = c.th, t0 = th0.clone();
        t0[1] = clip(th0[1] * 1.0, cfg.kapMin, cfg.kapMax);   // single curvature start; direction kept at R 50 mm
        t0[0] = th0[0] + Math.asin(Math.min(th0[1] * 25, 1)) - Math.asin(Math.min(t0[1] * 25, 1));
        Gn g = gn(E, h, t0, c.prior, cfg.ffSigma, cfg.ffMaxit, null);
        double s = 0;
        for (double r : g.res) { double q = r / cfg.ffSigma; s += q * q; }
        double c2 = (s + g.chi2p) / ndf;
        c.thFit = g.th; c.chi2nFit = c2;
        if (!g.conv) c.status = "noconv";
        else if (g.th[1] <= cfg.kapMin * 1.0001 || g.th[1] >= cfg.kapMax * 0.9999) c.status = "kbound";
        else if (c2 >= cfg.ffChi2nMax) c.status = "chi2";
        else c.status = "ok";
    }

    // ---------------------------------------------------------------- seeds

    /** ATOF seeds: one per in-time cluster, at its bar hit of highest energy (any hit when the cluster has no bar hit). */
    private List<double[]> atofSeeds(EventContext ctx) {
        List<double[]> rows = new ArrayList<>();
        for (double[] a : ctx.atof()) if (a[0] > cfg.atofT0 && a[0] < cfg.atofT1) rows.add(a);
        double[] cids = rows.stream().mapToDouble(a -> a[5]).distinct().sorted().toArray();
        List<double[]> out = new ArrayList<>();
        for (double cid : cids) {
            boolean bar = false;
            for (double[] a : rows) if (a[5] == cid && a[6] == 10) bar = true;
            double[] best = null;
            for (double[] a : rows) {
                if (a[5] != cid || (bar && a[6] != 10)) continue;
                if (best == null || a[4] > best[4]) best = a;
            }
            // phi, R, z, sigma z, bar
            out.add(new double[] {Math.atan2(best[2], best[1]), Math.hypot(best[1], best[2]), best[3], cfg.sigzA, bar ? 1 : 0});
        }
        return out;
    }

    /** ATOF + electron-vz seeded search on the hits in mask (events with a forward electron only); each seed independent. */
    private List<Pass2Candidate> findS(Ev E, boolean[] mask) {
        List<Pass2Candidate> out = new ArrayList<>();
        if (count(mask) < 4 || !E.ctx.hasElectron()) return out;
        List<double[]> seeds = atofSeeds(E.ctx);
        double vz0 = E.ctx.eleVz();
        double[] KG = cfg.kgrid, ph0 = cfg.ph0S;
        int nk = KG.length, np = ph0.length;
        for (int si = 0; si < seeds.size(); si++) {
            double[] sd = seeds.get(si);
            double pA = sd[0], RA = sd[1], zA = sd[2], sz = sd[3];
            double[] aA = new double[nk], sA = new double[nk];
            double[] T0k = new double[nk];
            for (int ki = 0; ki < nk; ki++) {
                aA[ki] = asinClip(KG[ki] * RA / 2); sA[ki] = 2 * aA[ki] / KG[ki];
                T0k[ki] = (zA - vz0) / sA[ki];
            }
            boolean[] av = mask.clone();
            for (int rep = 0; rep < cfg.nrepS; rep++) {
                int[][] byl = E.byLayer(av);
                double[][] ak = layerArcs(KG);
                int bestI = -1; double bestN = -1, bestS = 0;
                for (int ki = 0; ki < nk; ki++) {
                    for (int pi = 0; pi < np; pi++) {
                        double P0 = pA - aA[ki] + ph0[pi];
                        double[] ns = score(E, byl, P0, ki, vz0, T0k[ki], ak);
                        if (bestI < 0 || ns[0] > bestN || (ns[0] == bestN && ns[1] < bestS)) { bestI = ki * np + pi; bestN = ns[0]; bestS = ns[1]; }
                    }
                }
                if (bestN < 3) break;
                int pi = bestI % np, ki = bestI / np;
                double[] th0 = {pA - aA[ki] + ph0[pi], KG[ki], vz0, T0k[ki]};
                double[][] prior = {{2, vz0, cfg.sigvz}, {3, T0k[ki], sz / sA[ki]}};
                double[] atof = {RA, pA, cfg.sigA};   // azimuth about the AHDC axis, not about the beam
                Pass2Candidate c = fitCluster(E, th0, prior, av, atof, 'S');
                if (c == null) break;
                out.add(c);
                for (int h : c.hits) av[h] = false;
            }
        }
        return out;
    }

    /** AHDC-only search over the full azimuth; vz prior from the electron when present; t scanned; iterative hit removal. */
    private List<Pass2Candidate> findA(Ev E, boolean[] mask) {
        List<Pass2Candidate> out = new ArrayList<>();
        if (count(mask) < 4) return out;
        boolean ele = E.ctx.hasElectron();
        double vz0 = ele ? E.ctx.eleVz() : 0.0, sv = ele ? cfg.sigvz : cfg.sigvzNoEle;
        double[] KG = cfg.kgrid, ph0 = cfg.ph0A, TT = cfg.tgrid;
        int nk = KG.length, np = ph0.length, nt = TT.length;
        double[][] ak = layerArcs(KG);
        boolean[] av = mask.clone();
        for (int rep = 0; rep < cfg.nrepA; rep++) {
            int[][] byl = E.byLayer(av);
            int bestI = -1; double bestN = -1, bestS = 0;
            for (int ki = 0; ki < nk; ki++)
                for (int pi = 0; pi < np; pi++)
                    for (int ti = 0; ti < nt; ti++) {
                        double[] ns = score(E, byl, ph0[pi], ki, vz0, TT[ti], ak);
                        if (bestI < 0 || ns[0] > bestN || (ns[0] == bestN && ns[1] < bestS)) { bestI = (ki * np + pi) * nt + ti; bestN = ns[0]; bestS = ns[1]; }
                    }
            if (bestN < 4) break;
            int ti = bestI % nt, pi = (bestI / nt) % np, ki = bestI / (nt * np);
            double[] th0 = {ph0[pi], KG[ki], vz0, TT[ti]};
            double[][] prior = {{2, vz0, sv}, {3, cfg.tPrior, cfg.tPriorSig}};
            Pass2Candidate c = fitCluster(E, th0, prior, av, null, 'A');
            if (c == null) break;
            out.add(c);
            for (int h : c.hits) av[h] = false;
        }
        return out;
    }

    /** arc term asin(kappa R / 2) [0] and path s = 2 asin(kappa R / 2) / kappa [1] per curvature and layer. */
    private static double[][] layerArcs(double[] KG) {
        double[][] ak = new double[2 * KG.length][8];
        for (int ki = 0; ki < KG.length; ki++)
            for (int l = 0; l < 8; l++) {
                double R = Pass2Config.RAD_L[l];
                double a = asinClip(KG[ki] * R / 2);
                ak[2 * ki][l] = a; ak[2 * ki + 1][l] = 2 * a / KG[ki];
            }
        return ak;
    }

    /**
     * Grid score of one trial helix: number of layers with a hit within tol_grid, and the sum over layers of the best
     * residual (tol_grid for a layer without one). The beam offset enters through the wire azimuth at z = 0 only; its effect on
     * the wire radius and on the stereo slope is neglected, as it is small against tol_grid. The fit uses the wire point at z.
     */
    private double[] score(Ev E, int[][] byl, double P0, int ki, double vz, double T, double[][] ak) {
        double nlay = 0, sab = 0, tol = cfg.tolGrid;
        for (int l = 0; l < 8; l++) {
            int[] hl = byl[l];
            if (hl.length == 0) continue;
            double R = Pass2Config.RAD_L[l], a = ak[2 * ki][l], s = ak[2 * ki + 1][l];
            double z = vz + T * s, pa = P0 + a, em = Double.POSITIVE_INFINITY;
            for (int h : hl) {
                double r = R * wrap(pa - E.base[h] - E.sl[h] * z);
                double e = Math.abs(Math.abs(r) - E.doca[h]);
                em = Math.min(em, e);
            }
            boolean ok = em < tol;
            if (ok) nlay += 1;
            sab += ok ? em : tol;
        }
        return new double[] {nlay, sab};
    }

    // ---------------------------------------------------------------- candidate fit

    /** Select hits near the trial helix, refit, reselect. */
    private Pass2Candidate fitCluster(Ev E, double[] th0, double[][] prior, boolean[] mask, double[] atof, char seed) {
        double[] th = th0.clone();
        double sig = cfg.sigH;
        int[] h;
        for (int rep = 0; rep < 3; rep++) {
            h = select(E, th, mask);
            if (E.nlay(h) < 3) return null;
            th = gn(E, h, th, prior, sig, 4, atof).th;
        }
        h = select(E, th, mask);
        if (h.length == 0) return null;
        th = gn(E, h, th, prior, sig, 2, atof).th;
        h = select(E, th, mask);
        if (h.length < 3) return null;
        Gn g = gn(E, h, th, prior, sig, 1, atof);
        double s = 0;
        for (double r : g.res) { double q = r / sig; s += q * q; }
        return new Pass2Candidate(seed, g.th, s / Math.max(h.length - 2, 1), h, E.nlay(h), prior);
    }

    /** Hits within tol_fit of the helix, at most maxper per layer, smallest residual first, layer by layer. */
    private int[] select(Ev E, double[] th, boolean[] mask) {
        int[] hs = new int[count(mask)];
        int k = 0;
        for (int i = 0; i < E.n; i++) if (mask[i]) hs[k++] = i;
        double[] e = new double[hs.length];
        resid(E, hs, th, e, null, null);
        for (int i = 0; i < e.length; i++) e[i] = Math.abs(e[i]);
        int[] keep = new int[hs.length];
        int nk = 0;
        for (int l = 0; l < 8; l++) {
            List<Integer> idx = new ArrayList<>();
            for (int i = 0; i < hs.length; i++) if (E.L[hs[i]] == l && e[i] < cfg.tolFit) idx.add(i);
            idx.sort((p, q) -> Double.compare(e[p], e[q]));   // stable
            for (int j = 0; j < Math.min(cfg.maxper, idx.size()); j++) keep[nk++] = hs[idx.get(j)];
        }
        return Arrays.copyOf(keep, nk);
    }

    /** hit residuals (signed distance minus doca, mm) at th; a and s receive the arc term and path when not null. */
    private static void resid(Ev E, int[] h, double[] th, double[] res, double[] aOut, double[] sOut) {
        double p0 = th[0], k = th[1], vz = th[2], t = th[3];
        double bx = E.ctx.beamX(), by = E.ctx.beamY();
        double[] w = new double[2];
        for (int i = 0; i < h.length; i++) {
            int j = h[i];
            double Rh = E.R[j];
            double a = asinClip(k * Rh / 2), s = 2 * a / k, z = vz + t * s;
            E.wm.at(j, z, w);
            double Rp = w[0], php = w[1];
            if (!(bx == 0 && by == 0)) {   // wire point seen from the beam, first order in |beam| / R
                double cs = Math.cos(w[1]), sn = Math.sin(w[1]);
                Rp = w[0] - (bx * cs + by * sn);
                php = w[1] - (-bx * sn + by * cs) / w[0];
            }
            double ap = asinClip(k * Rp / 2);
            double r = Rp * wrap(p0 + ap - php);
            double sg = r < 0 ? -1 : 1;
            if (Double.isNaN(r)) sg = r;
            res[i] = r - sg * E.doca[j];
            if (aOut != null) { aOut[i] = a; sOut[i] = s; }
        }
    }

    private record Gn(double[] th, double[] res, double chi2p, boolean conv) {}

    /**
     * Gauss-Newton on th = (phi0, kappa, vz, t) with priors {index, value, sigma} and the optional ATOF term
     * {R, phi, sigma}; the least-squares step is the minimum-norm SVD solution.
     */
    private Gn gn(Ev E, int[] h, double[] th, double[][] prior, double sig, int nit, double[] atof) {
        th = th.clone();
        boolean conv = false;
        int nh = h.length, m = nh + prior.length + (atof != null ? 1 : 0);
        double[] res = new double[nh], a = new double[nh], s = new double[nh];
        for (int it = 0; it < nit; it++) {
            double p0 = th[0], k = th[1], t = th[3];
            resid(E, h, th, res, a, s);
            double[][] J = new double[m][4];
            double[] rv = new double[m];
            for (int i = 0; i < nh; i++) {
                double Rh = E.R[h[i]], sl = E.sl[h[i]];
                rv[i] = res[i] / sig;
                double q = k * Rh / 2;
                double c = 1 / Math.sqrt(1 - clip(q * q, 0, 0.99));
                double da = Rh / 2 * c, ds = 2 * da / k - 2 * a[i] / (k * k);
                J[i][0] = Rh / sig;
                J[i][1] = Rh * (da - sl * t * ds) / sig;
                J[i][2] = -Rh * sl / sig;
                J[i][3] = -Rh * sl * s[i] / sig;
            }
            int r = nh;
            for (double[] p : prior) {
                int pi = (int) p[0];
                J[r][pi] = 1 / p[2];
                rv[r++] = (th[pi] - p[1]) / p[2];
            }
            if (atof != null) {
                double RA = atof[0], pA = atof[1], sA = atof[2];
                double aA = Math.asin(Math.min(k * RA / 2, 1));
                rv[r] = RA * wrap(p0 + aA - pA) / sA;
                double q = k * RA / 2;
                J[r][0] = RA / sA;
                J[r][1] = RA * (RA / 2) / Math.sqrt(Math.max(1 - q * q, 1e-3)) / sA;
            }
            if (!finite(J, rv)) break;   // no solution for non-finite input: stop iterating
            double[] d = lstsq(J, rv);
            d[1] = clip(d[1], -DK_MAX, DK_MAX);
            for (int i = 0; i < 4; i++) th[i] = th[i] + d[i];
            th[1] = clip(th[1], cfg.kapMin, cfg.kapMax);
            if (Math.abs(d[0]) < cfg.convDphi && Math.abs(d[1]) < DK_CONV) conv = true;
        }
        resid(E, h, th, res, null, null);
        double chi2p = 0;
        for (double[] p : prior) { double q = (th[(int) p[0]] - p[1]) / p[2]; chi2p += q * q; }
        if (atof != null) {
            double aA = Math.asin(Math.min(th[1] * atof[0] / 2, 1));
            double q = atof[0] * wrap(th[0] + aA - atof[1]) / atof[2];
            chi2p += q * q;
        }
        return new Gn(th, res, chi2p, conv);
    }

    /** minimum-norm least-squares solution of J d = -rv. */
    private static double[] lstsq(double[][] J, double[] rv) {
        double[] b = new double[rv.length];
        for (int i = 0; i < rv.length; i++) b[i] = -rv[i];
        return new SingularValueDecomposition(new Array2DRowRealMatrix(J, false)).getSolver().solve(new ArrayRealVector(b, false)).toArray();
    }

    // ---------------------------------------------------------------- numerics

    /** ((x + pi) mod 2 pi) - pi with a floored modulus (result in [-pi, pi)). */
    public static double wrap(double x) {
        double y = x + Math.PI, m;
        if (y >= 0) m = y < TWO_PI ? y : (y < FOUR_PI ? y - TWO_PI : y % TWO_PI);
        else m = y > -TWO_PI ? y : (y > -FOUR_PI ? y + TWO_PI : y % TWO_PI);
        if (m < 0) m += TWO_PI;
        else if (m == 0) m = 0.0;
        return m - Math.PI;
    }

    static double asinClip(double v) { return Math.asin(clip(v, -1, 1)); }

    static double clip(double v, double lo, double hi) { return Math.min(Math.max(v, lo), hi); }

    private static int count(boolean[] m) { int c = 0; for (boolean b : m) if (b) c++; return c; }

    private static boolean finite(double[][] J, double[] rv) {
        for (double v : rv) if (!Double.isFinite(v)) return false;
        for (double[] row : J) for (double v : row) if (!Double.isFinite(v)) return false;
        return true;
    }
}
