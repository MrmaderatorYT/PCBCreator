package com.ccs.pcbcreator.core;

/**
 * Procurement and fitting overrides for one existing physical component. Null means inherit; an
 * authored empty string clears an inherited field. The footprint and terminal map never change.
 */
public final class AssemblyOverride {
    public Boolean fitted;
    public String value, manufacturer, mpn, supplier, supplierPartNumber, notes;

    public AssemblyOverride copy() {
        AssemblyOverride o = new AssemblyOverride();
        o.fitted = fitted;
        o.value = value;
        o.manufacturer = manufacturer;
        o.mpn = mpn;
        o.supplier = supplier;
        o.supplierPartNumber = supplierPartNumber;
        o.notes = notes;
        return o;
    }
}
