package com.ccs.pcbcreator.core;

import java.util.*;

/** Built-in engineering library. Dimensions are nominal; verify vendor drawings before fabrication. */
public final class Library {
 private static final List<Part> PARTS;
 private static final Map<String,Part> INDEX;
 static {
  List<Part> list=new ArrayList<>();
  list.add(two("resistor_axial","Axial resistor DIN0207","Passive","R","10k",10.16,6.3,2.5,1.8,.8));
  list.add(two("resistor_0805","Resistor 0805","Passive","R","10k",2.0,2,1.25,1.2,0));
  list.add(two("resistor_0603","Resistor 0603","Passive","R","10k",1.6,1.6,.8,.9,0));
  list.add(two("capacitor_0805","Capacitor 0805","Passive","C","100n",2,2,1.25,1.2,0));
  list.add(two("capacitor_disc","Ceramic disc capacitor","Passive","C","100n",5.08,5,3,1.8,.8));
  list.add(polar("capacitor_electrolytic","Electrolytic capacitor 5 mm","Passive","C","10u",2,5,5,1.7,.8,"+","-"));
  list.add(polar("diode_do41","Diode DO-41","Semiconductor","D","1N4007",10.16,5.2,2.7,2,.9,"K","A"));
  list.add(polar("diode_sod123","Diode SOD-123","Semiconductor","D","1N4148",3.4,2.7,1.6,1.1,0,"K","A"));
  list.add(polar("led_5mm","LED 5 mm","Semiconductor","D","RED",2.54,5,5,1.8,.9,"K","A"));
  list.add(polar("led_0805","LED 0805","Semiconductor","D","RED",2,2,1.25,1.2,0,"K","A"));
  list.add(two("crystal_hc49","Crystal HC49 horizontal","Passive","Y","16MHz",4.88,11,4.6,2,.9));
  list.add(two("fuse_5x20","Fuse 5x20 holder","Protection","F","500mA",22.5,26,8,3,1.3));
  list.add(header("header_1x02",2,1,2.54,"Connector 1x02","J"));
  list.add(header("header_1x03",3,1,2.54,"Connector 1x03","J"));
  list.add(header("header_1x04",4,1,2.54,"Connector 1x04","J"));
  list.add(header("header_1x06",6,1,2.54,"Connector 1x06","J"));
  list.add(header("header_2x03",3,2,2.54,"AVR ICSP 2x03","J"));
  list.add(header("terminal_2",2,1,5.08,"Terminal block 2 positions","J"));
  list.add(dip("ne555_dip8","NE555 timer DIP-8","U",new String[]{"GND","TRIG","OUT","RESET","CTRL","THRES","DISCH","VCC"},new String[]{"power_in","input","output","input","passive","input","output","power_in"},7.62));
  list.add(dip("lm358_dip8","LM358 dual op amp DIP-8","U",new String[]{"OUT1","IN1-","IN1+","V-","IN2+","IN2-","OUT2","V+"},new String[]{"output","input","input","power_in","input","input","output","power_in"},7.62));
  list.add(dip("atmega328p_dip28","ATmega328P DIP-28","U",new String[]{"RESET","PD0/RX","PD1/TX","PD2","PD3","PD4","VCC","GND","XTAL1","XTAL2","PD5","PD6","PD7","PB0","PB1","PB2","PB3/MOSI","PB4/MISO","PB5/SCK","AVCC","AREF","GND","PC0","PC1","PC2","PC3","PC4/SDA","PC5/SCL"},new String[]{"input","input","output","passive","passive","passive","power_in","power_in","input","output","passive","passive","passive","passive","passive","passive","passive","passive","passive","power_in","input","power_in","passive","passive","passive","passive","passive","passive"},7.62));
  list.add(dip("74hc595_dip16","74HC595 shift register DIP-16","U",new String[]{"QB","QC","QD","QE","QF","QG","QH","GND","QH'","SRCLR","SRCLK","RCLK","OE","SER","QA","VCC"},new String[]{"output","output","output","output","output","output","output","power_in","output","input","input","input","input","input","output","power_in"},7.62));
  list.add(three("npn_to92","NPN transistor TO-92","Q","2N3904",new String[]{"E","B","C"},new String[]{"passive","input","passive"},false));
  list.add(three("pnp_to92","PNP transistor TO-92","Q","2N3906",new String[]{"E","B","C"},new String[]{"passive","input","passive"},false));
  list.add(three("lm7805_to220","7805 regulator TO-220","U","7805",new String[]{"IN","GND","OUT"},new String[]{"power_in","power_in","power_out"},true));
  list.add(three("nmos_sot23","N-MOSFET SOT-23","Q","2N7002",new String[]{"G","S","D"},new String[]{"input","passive","passive"},false));
  list.add(nano());
  list.add(button());
  PARTS=Collections.unmodifiableList(list);Map<String,Part> map=new LinkedHashMap<>();for(Part p:list)map.put(p.id,p);INDEX=Collections.unmodifiableMap(map);
 }
 private Library(){}
 public static List<Part> all(){return PARTS;}
 public static Part get(String id){return INDEX.get(id);}
 public static List<Part> search(String q){String text=q==null?"":q.trim().toLowerCase(Locale.ROOT);List<Part> result=new ArrayList<>();for(Part p:PARTS)if((p.name+" "+p.id+" "+p.category+" "+p.defaultValue).toLowerCase(Locale.ROOT).contains(text))result.add(p);return Collections.unmodifiableList(result);}
 private static Part two(String id,String name,String category,String prefix,String value,double pitch,double w,double h,double diameter,double drill){return polar(id,name,category,prefix,value,pitch,w,h,diameter,drill,"1","2");}
 private static Part polar(String id,String name,String cat,String prefix,String value,double pitch,double w,double h,double diameter,double drill,String n1,String n2){return new Part(id,name,cat,prefix,value,w,h,Arrays.asList(new Pin("1",n1,"passive",-6,0),new Pin("2",n2,"passive",6,0)),Arrays.asList(new Pad("1",-pitch/2,0,diameter,drill>0?diameter:Math.max(.8,h),drill,drill>0),new Pad("2",pitch/2,0,diameter,drill>0?diameter:Math.max(.8,h),drill,drill>0)));}
 private static Part header(String id,int rows,int columns,double pitch,String name,String prefix){List<Pin> pins=new ArrayList<>();List<Pad> pads=new ArrayList<>();for(int row=0;row<rows;row++)for(int col=0;col<columns;col++){String n=String.valueOf(row*columns+col+1);pins.add(new Pin(n,n,"passive",col==0?-6:6,(row-(rows-1)/2.0)*2.54));pads.add(new Pad(n,(col-(columns-1)/2.0)*pitch,(row-(rows-1)/2.0)*pitch,columns==1&&pitch>3?2.8:1.8,columns==1&&pitch>3?2.8:1.8,pitch>3?1.2:1,col!=0||row!=0));}return new Part(id,name,"Connector",prefix,name,columns*pitch+1,rows*pitch+1,pins,pads);}
 private static Part dip(String id,String name,String prefix,String[] names,String[] types,double rowPitch){int side=names.length/2;List<Pin> pins=new ArrayList<>();List<Pad> pads=new ArrayList<>();for(int i=0;i<names.length;i++){boolean left=i<side;int row=left?i:names.length-1-i;String n=String.valueOf(i+1);double y=(row-(side-1)/2.0)*2.54;pins.add(new Pin(n,names[i],types[i],left?-10:10,y));pads.add(new Pad(n,left?-rowPitch/2:rowPitch/2,y,1.8,1.8,.8,i!=0));}return new Part(id,name,"IC",prefix,name.split(" ")[0],rowPitch-1.1,side*2.54+1,pins,pads);}
 private static Part three(String id,String name,String prefix,String value,String[] names,String[] types,boolean to220){List<Pin> pins=new ArrayList<>();List<Pad> pads=new ArrayList<>();for(int i=0;i<3;i++){String n=String.valueOf(i+1);pins.add(new Pin(n,names[i],types[i],i==2?7:-7,(i==1?3:0)));if(id.equals("nmos_sot23"))pads.add(new Pad(n,i==2?.95:-.95,i==2?0:(i==0?-.95:.95),.9,.9,0,false));else pads.add(new Pad(n,(i-1)*(to220?2.54:1.27),0,to220?2:1,to220?2:1,to220?1:.65,i!=0));}return new Part(id,name,"Semiconductor",prefix,value,id.equals("nmos_sot23")?2.9:to220?10:4.8,id.equals("nmos_sot23")?1.3:to220?4.5:3.5,pins,pads);}
 private static Part nano(){String[] names={"TX1","RX0","RST","GND","D2","D3","D4","D5","D6","D7","D8","D9","D10","D11","D12","D13","3V3","AREF","A0","A1","A2","A3","A4","A5","A6","A7","5V","RST","GND","VIN"};List<Pin> pins=new ArrayList<>();List<Pad> pads=new ArrayList<>();for(int i=0;i<30;i++){boolean left=i<15;int row=left?i:29-i;String n=String.valueOf(i+1);String type=names[i].equals("VIN")||names[i].equals("GND")||names[i].equals("5V")?"power_in":names[i].equals("3V3")?"power_out":names[i].equals("TX1")?"output":names[i].equals("RX0")||names[i].equals("RST")||names[i].equals("AREF")||names[i].equals("A6")||names[i].equals("A7")?"input":"passive";pins.add(new Pin(n,names[i],type,left?-13:13,(row-7)*2.54));pads.add(new Pad(n,left?-7.62:7.62,(row-7)*2.54,1.8,1.8,1,i!=0));}return new Part("arduino_nano","Arduino Nano 30-pin module","Module","A","Nano",18,45,pins,pads);}
 private static Part button(){return new Part("switch_tactile","Tactile switch 6x6","Switch","SW","Push",6,6,Arrays.asList(new Pin("1","A","passive",-6,-2.5),new Pin("2","A","passive",-6,2.5),new Pin("3","B","passive",6,-2.5),new Pin("4","B","passive",6,2.5)),Arrays.asList(new Pad("1",-3.25,-2.25,1.8,1.8,1,true),new Pad("2",-3.25,2.25,1.8,1.8,1,true),new Pad("3",3.25,-2.25,1.8,1.8,1,true),new Pad("4",3.25,2.25,1.8,1.8,1,true)));}
}
