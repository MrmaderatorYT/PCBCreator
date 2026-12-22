package com.ccs.pcbcreator.ui;

import com.ccs.pcbcreator.core.Part;

/** Browser grouping only. Electrical categories in project files stay intact. */
enum PartSection {
    ALL("All sections", "Усі розділи"),
    CUSTOM("My parts", "Мої компоненти"),
    RESISTORS("Resistors", "Резистори"),
    CAPACITORS("Capacitors", "Конденсатори"),
    INDUCTORS("Inductors", "Котушки", "індуктивність дросель"),
    DIODES("Diodes", "Діоди"),
    LED("LEDs", "Світлодіоди"),
    TRANSISTORS("Transistors", "Транзистори"),
    REGULATORS("Regulators", "Стабілізатори"),
    MCU("Microcontrollers", "Мікроконтролери", "контролер avr"),
    LOGIC("Logic", "Логіка", "мікросхеми"),
    IC("Integrated circuits", "Мікросхеми"),
    MODULES("Modules", "Модулі"),
    HEADERS("Pin headers", "Роз’єми", "роз'єми розєми гребінка connector"),
    TERMINALS("Terminal blocks", "Клемники", "роз’єми клема"),
    SWITCHES("Switches", "Перемикачі", "кнопка"),
    CRYSTALS("Crystals", "Кварци", "резонатор"),
    FUSES("Fuses", "Запобіжники", "захист");
    final String en, uk, keywords;

    PartSection(String en, String uk) {
        this(en, uk, "");
    }

    PartSection(String en, String uk, String keywords) {
        this.en = en;
        this.uk = uk;
        this.keywords = keywords;
    }

    static PartSection of(Part part) {
        if (part.id.startsWith("custom_")) return CUSTOM;
        if (part.id.startsWith("led_")) return LED;
        if (part.id.startsWith("terminal_")) return TERMINALS;
        if (part.id.startsWith("74hc")) return LOGIC;
        if (part.id.startsWith("atmega") || part.id.startsWith("attiny")) return MCU;
        switch (part.prefix) {
            case "R":
                return RESISTORS;
            case "C":
                return CAPACITORS;
            case "L":
                return INDUCTORS;
            case "D":
                return DIODES;
            case "Q":
                return TRANSISTORS;
            case "J":
                return HEADERS;
            case "A":
                return MODULES;
            case "SW":
                return SWITCHES;
            case "F":
                return FUSES;
            case "Y":
                return CRYSTALS;
            default:
                return part.id.endsWith("_to220") ? REGULATORS : IC;
        }
    }
}
