# Third-party notices

PCBCreator's production runtime uses its authored Java code, the Android platform API, and JTS Topology Suite 1.20.0 for robust copper polygon geometry. No Fritzing artwork, Altium proprietary code/assets, Kotlin runtime, JavaDroid compiler payload or WireDroid native compiler binary is bundled.

JTS is distributed under its Eclipse Distribution License 1.0 option. The exact upstream copyright, conditions and disclaimers are bundled in `app/src/main/assets/licenses/JTS-1.20.0-EDL.txt` and mirrored in `docs/licenses`. The upstream OSGeo BSD notice for contributed code and the JTS licensing notices are included alongside it. Upstream source and notices: [JTS 1.20.0](https://github.com/locationtech/jts/tree/1.20.0), [EDL 1.0](https://github.com/locationtech/jts/blob/1.20.0/LICENSE_EDLv1.txt), [OSGeo BSD](https://github.com/locationtech/jts/blob/1.20.0/OSGEO_LICENSE.txt), and [licensing details](https://github.com/locationtech/jts/blob/1.20.0/LICENSES.md). The app selects the EDL option and does not modify JTS.

The repository uses Android Gradle Plugin and Gradle for building, and JUnit 4/AndroidX Test/Espresso in test artifacts. These are development/test dependencies under their upstream licenses; they are not dependencies of the production runtime. Retain notices distributed with their upstream packages.

DroidEditorArchitecture (JavaDroid) and WireDroid were studied as reference architectures. Their source is GPL-3.0-or-later; WireDroid's Fritzing descriptions/artwork carry CC BY-SA notices. If any such source or artwork is copied in future, its applicable license and attribution must accompany that addition. The current app uses newly authored library geometry and implementations.

Technical export behavior was checked against Ucamco Gerber documentation, KiCad format documentation where applicable, and the ngspice reference manual. Their documentation is referenced, not redistributed as application assets.
