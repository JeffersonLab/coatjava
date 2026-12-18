package org.jlab.detector.geant4.v2;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jlab.detector.volume.G4Pcone;
import org.jlab.detector.volume.G4Trd;
import org.jlab.detector.volume.G4World;
import org.jlab.geom.base.ConstantProvider;
import static org.jlab.detector.units.SystemOfUnits.Length;

/**
 *
 * @author Ethan Cline
 */
public final class MUCALGeant4Factory extends Geant4Factory {

    public static final double DEFAULT_THETA_CUT_DEG = 30.0;

    private final double Dat25deg = 596.*Length.mm; // distance of the upstream face from the target at 25 deg
    private final double ThetaU   = Math.toRadians(25); // deg
    private final double ThetaMin = Math.toRadians(7);  // deg
    private final double ThetaMax = Math.toRadians(30); // deg, sets the size of the crystal grid
    private final double ThetaCut;                      // deg, outer acceptance cut (crystals and mother volume)
    private final double CwidthU = 13*Length.mm;
    private final double CwidthD = 17*Length.mm;
    private final double Clength = 190*Length.mm;
    private final double microgap = 0.5*Length.mm;

    private final G4Pcone mucalVolume;

    // z planes and outer radii of the mucal mother volume, used to build the shield
    private double[] mucalZ;
    private double[] mucalOR;

    // size of the crystal grid for the 30-deg calorimeter (set by ThetaMax, independent of ThetaCut)
    private final int nCrystalMax;

    // component number -> index of the crystal in the list filled by createCrystals
    private final Map<Integer, Integer> componentToIndex = new HashMap<>();

    public MUCALGeant4Factory(ConstantProvider provider) {
        this(provider, DEFAULT_THETA_CUT_DEG);
    }

    /**
     * @param provider    constant provider (currently unused)
     * @param thetaCutDeg outer polar-angle cut in degrees (Perl: makeEcal argument)
     */
    public MUCALGeant4Factory(ConstantProvider provider, double thetaCutDeg) {

        ThetaCut = Math.toRadians(thetaCutDeg);
        nCrystalMax = computeGridSize();

        motherVolume = new G4World("root");

        mucalVolume = createMotherVolume();
        mucalVolume.setMother(motherVolume);

        G4Pcone shieldVolume = createShield(thetaCutDeg);
        shieldVolume.setMother(motherVolume);

        List<G4Trd> crystals = createCrystals(provider);
        for (G4Trd crystal : crystals) {
            crystal.setMother(mucalVolume);
        }
        properties.put("email", "ewcline@mit.edu");
        properties.put("author", "cline");
        properties.put("date", "3/23/26");
    }

    // Perl: buildEcal_motherVolume
    private G4Pcone createMotherVolume() {

        double otheta = ThetaCut + Math.toRadians(0.0);
        double itheta = ThetaMin - Math.toRadians(0.3);

        double zU = Dat25deg + 1*Length.mm;
        double zD = Dat25deg + Clength + 14*Length.mm;

        double rminU = zU * ( Math.tan(ThetaU) - Math.tan(ThetaU - itheta) )*Math.cos(ThetaU);
        double rmaxU = zU * ( Math.tan(ThetaU) + Math.tan(otheta - ThetaU) )*Math.cos(ThetaU);
        double rminD = zD * ( Math.tan(ThetaU) - Math.tan(ThetaU - itheta) )*Math.cos(ThetaU);
        double rmaxD = zD * ( Math.tan(ThetaU) + Math.tan(otheta - ThetaU) )*Math.cos(ThetaU);

        int nplanes = 4;
        double[] zs = {rmaxU/Math.tan(otheta), rminU/Math.tan(itheta), rmaxD/Math.tan(otheta), rminD/Math.tan(itheta)};
        double[] ir = {rmaxU, rminU, zs[2]*Math.tan(itheta), rminD};
        double[] or = {rmaxU, zs[1]*Math.tan(otheta), rmaxD, rminD};

        mucalZ  = zs;
        mucalOR = or;

        return new G4Pcone("mucal", 0, 2*Math.PI, nplanes, zs, ir, or);
    }

    // shield around the calorimeter: the planes in contact
    // with the calorimeter are computed from the mucal mother volume
    private G4Pcone createShield(double thetaCutDeg) {

        int nplanes = 9;
        double[] iradius   = {mucalOR[0], mucalOR[2], mucalOR[3], 105.2*Length.mm, 105.2*Length.mm, 113.3*Length.mm, 134.8*Length.mm, 150*Length.mm,   150*Length.mm};
        double[] oradius   = {457*Length.mm, 614*Length.mm, 740*Length.mm, 784*Length.mm, 798*Length.mm, 798*Length.mm, 882.5*Length.mm, 627.9*Length.mm, 150.1*Length.mm};
        double[] zpos_root = {mucalZ[0],  mucalZ[2],  mucalZ[3],  888*Length.mm,   888*Length.mm,   951*Length.mm,   1132.3*Length.mm, 1251*Length.mm, 1473.8*Length.mm};

        if(Math.abs(thetaCutDeg - 15) < 1e-6) {
            nplanes   = 5;
            iradius   = new double[]{mucalOR[2], mucalOR[3], 150*Length.mm, 150*Length.mm, 150*Length.mm};
            oradius   = new double[]{mucalOR[2], 224*Length.mm, 335*Length.mm, 368*Length.mm, 150.1*Length.mm};
            zpos_root = new double[]{mucalZ[2],  mucalZ[3],  1251*Length.mm, 1370*Length.mm, 1473.8*Length.mm};
        }

        return new G4Pcone("mucal_shield", 0, 2*Math.PI, nplanes, zpos_root, iradius, oradius);
    }

    // number of crystals per side of the grid (uses ThetaMax = 30 deg)
    private int computeGridSize() {
        double Crmax = (Dat25deg+Clength/2.) * ( Math.tan(ThetaU) + Math.tan(ThetaMax - ThetaU) )*Math.cos(ThetaU);
        double Cwidth = (CwidthU+CwidthD)/2. + microgap;
        return 2*((int)(Crmax / Cwidth)+0);
    }

    /**
     * Component number from grid indices (both starting from 1):
     * component = (idY-1) * nCrystalMax + idX, ranging from 1 to nCrystalMax^2
     * Inverse: idX = (component-1) % nCrystalMax + 1, idY = (component-1) / nCrystalMax + 1
     */
    public int getComponentNumber(int idX, int idY) {
        return (idY-1)*nCrystalMax + idX;
    }

    
    private List<G4Trd> createCrystals(ConstantProvider cp) {

        double Crmin = (Dat25deg+Clength/2.) * ( Math.tan(ThetaU) - Math.tan(ThetaU - ThetaMin) )*Math.cos(ThetaU);
        double Crcut = (Dat25deg+Clength/2.) * ( Math.tan(ThetaU) + Math.tan(ThetaCut - ThetaU) )*Math.cos(ThetaU);
        double Cwidth = (CwidthU+CwidthD)/2. + microgap;
        int nCrystal = nCrystalMax;

        double dx1 = CwidthU/2.0;
        double dx2 = CwidthD/2.0;
        double dz = Clength/2.0;

        List<G4Trd> crystalVolumes = new ArrayList<>();

        for(int iX = 0; iX < nCrystal; iX++)
        {
            for(int iY = 0; iY < nCrystal; iY++)
            {
                double centerX = - nCrystal/2.*Cwidth + (double)iX*Cwidth + 0.5*Cwidth;
                double centerY = - nCrystal/2.*Cwidth + (double)iY*Cwidth + 0.5*Cwidth;

                double x12 = (centerX - 0.5*Cwidth)*(centerX - 0.5*Cwidth);
                double x22 = (centerX + 0.5*Cwidth)*(centerX + 0.5*Cwidth);
                double y12 = (centerY - 0.5*Cwidth)*(centerY - 0.5*Cwidth);
                double y22 = (centerY + 0.5*Cwidth)*(centerY + 0.5*Cwidth);

                double rad1 = Math.sqrt(x12 + y12);
                double rad2 = Math.sqrt(x22 + y22);
                double rad3 = Math.sqrt(x12 + y22);
                double rad4 = Math.sqrt(x22 + y12);
                if(rad1 > Crmin + microgap && rad1 < Crcut - microgap &&
                   rad2 > Crmin + microgap && rad2 < Crcut - microgap &&
                   rad3 > Crmin + microgap && rad3 < Crcut - microgap &&
                   rad4 > Crmin + microgap && rad4 < Crcut - microgap
                   )
                {
                    double rxy     = Math.sqrt(centerX*centerX + centerY*centerY);
                    double centerZ = (Dat25deg+Clength/2.)/Math.cos(ThetaU) - rxy*Math.sin(ThetaU);
                    double thetaX  = -Math.atan(centerX/centerZ);
                    double thetaY  = Math.atan(centerY/centerZ);

                    int idX = iX + 1;
                    int idY = iY + 1;
                    int component = getComponentNumber(idX, idY);
                    G4Trd crvolume = new G4Trd("mucal_" + idX + "_" + idY + "_" + component, dx1, dx2, dx1, dx2, dz);
                    crvolume.makeSensitive();
                    crvolume.setId(1, 1, idX, idY);
                    crvolume.rotate("zyx", 0, thetaX, thetaY);
                    crvolume.translate(centerX, centerY, centerZ);
                    componentToIndex.put(component, crystalVolumes.size());
                    crystalVolumes.add(crvolume);
                }
            }
        }

        return crystalVolumes;
    }

    public G4Trd getComponent(int sector, int layer, int component) {

        if(sector == 1 && layer == 1 && componentToIndex.containsKey(component)) {
            // crystals are daughters of the mucal Pcone, in the order they were created
            return (G4Trd) mucalVolume.getChildren().get(componentToIndex.get(component));
        }

        System.err.println("ERROR!!!");
        System.err.println("Component: sector: " + sector + ", layer: " + layer + ", component: " + component + " doesn't exist");
        throw new IndexOutOfBoundsException();
    }

    public G4Trd getComponentFromGrid(int idX, int idY) {
        return getComponent(1, 1, getComponentNumber(idX, idY));
    }

    /** @return {idX, idY} for the given component number */
    public int[] getGridIndices(int component) {
        return new int[]{(component-1) % nCrystalMax + 1, (component-1) / nCrystalMax + 1};
    }

    /** @return read-only map component number -> index in the crystal list */
    public Map<Integer, Integer> getComponentMap() {
        return Collections.unmodifiableMap(componentToIndex);
    }

    public int getGridSize() {
        return nCrystalMax;
    }

    public G4World getMother() {
        return motherVolume;
    }

    public static void main(String[] args) {
        ConstantProvider cp = null;//GeometryFactory.getConstants(DetectorType.MUCAL);
        MUCALGeant4Factory factory = new MUCALGeant4Factory(cp);
        
        factory.getAllVolumes().forEach(volume -> {
            System.out.println(volume.gemcString());
        });
    }
}
