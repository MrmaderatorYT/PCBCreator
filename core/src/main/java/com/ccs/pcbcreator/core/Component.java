package com.ccs.pcbcreator.core;

/** One placed symbol and footprint; schematic and board placement are independent. */
public final class Component {
 public String id=Ids.newId(),libraryId="resistor_axial",reference="R1",value="10k";
 public String sheetId="";
 public double sx,sy,x,y,rotation,schematicRotation;
 public boolean bottom,locked;
 /** Fit/procurement data for the base assembly; pads and copper remain even when not fitted. */
 public boolean fitted=true;
 public String manufacturer="",mpn="",supplier="",supplierPartNumber="",assemblyNotes="";
 public final java.util.Map<String,String> pinNets=new java.util.LinkedHashMap<>();
 public Component copy() { Component c=new Component();c.id=id;c.sheetId=sheetId;c.libraryId=libraryId;c.reference=reference;c.value=value;c.sx=sx;c.sy=sy;c.x=x;c.y=y;c.rotation=rotation;c.schematicRotation=schematicRotation;c.bottom=bottom;c.locked=locked;c.fitted=fitted;c.manufacturer=manufacturer;c.mpn=mpn;c.supplier=supplier;c.supplierPartNumber=supplierPartNumber;c.assemblyNotes=assemblyNotes;c.pinNets.putAll(pinNets);return c; }
}
