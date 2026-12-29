# Archived self-drawn navigation renderer

These source snapshots preserve the former phone TBT and Android Auto map presentation for reference. They are outside Gradle source sets and are not compiled into the application.

The active navigation architecture keeps route planning, `NaviSession`, guidance, voice, route selection, and Android Auto navigation ownership in the existing session/data layers. Phone and Android Auto navigation maps use AMap `AMapNaviView`. App-owned Compose UI remains responsible for maneuver cards, lanes, speed, controls, route selection, and host integration.

`SdkNaviTestActivity.kt` and `sdknavi-car-dhu-experiment.patch` preserve the SDK capability experiments that established the rendering options and lifecycle behavior. The garage-exit experiment notes remain here as historical work. Active debug indoor-fix injection stays in the Debug source set.
