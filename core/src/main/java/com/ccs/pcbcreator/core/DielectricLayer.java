package com.ccs.pcbcreator.core;

/**
 * Dielectric separating adjacent copper foils; metadata is nominal, not impedance certification.
 */
public final class DielectricLayer {
    public enum Type {
        CORE,
        PREPREG
    }

    public Type type = Type.CORE;
    public String material = "FR4";
    public double thickness = 1.53, epsilonR = 4.5, lossTangent = .02;

    public DielectricLayer copy() {
        DielectricLayer d = new DielectricLayer();
        d.type = type;
        d.material = material;
        d.thickness = thickness;
        d.epsilonR = epsilonR;
        d.lossTangent = lossTangent;
        return d;
    }
}
