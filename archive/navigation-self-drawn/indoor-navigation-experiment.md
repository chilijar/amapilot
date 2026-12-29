# Indoor navigation TODO

## Phase 1 — deterministic outbound-from-garage scenario

- [x] Expose the active navigation link ownership/type and parking-road flag in shared `NaviState` without changing guidance behavior.
- [x] Add debug-only injection for a garage starting coordinate, indoor floor, and short outbound route while leaving production defaults unchanged.
- [x] Start the production TBT stack from an injected garage origin, show the indoor floor picker, and apply the requested debug floor while keeping the existing `NaviSession` active.
- [ ] Verify the car can follow the injected route from the garage toward the street.
- [ ] Detect the deterministic garage-to-road transition from navigation link ownership/type and switch from the indoor map to the road navigation map without restarting guidance.
- [ ] Verify the indoor floor map is visible at route start, floor selection changes the rendered floor, and road map/route guidance is restored after exit.

## Phase 2 — complete entry and parking flow

- [ ] Add parking-link and stable-position diagnostics for road-to-garage entry and stopping inside the garage.
- [ ] Add a dwell/state policy for entry, parking, and exit transitions so camera control does not fight indoor-map framing.
- [ ] Verify entry and parking behavior on a real vehicle, where GPS loss, matched-location continuity, and garage link data can be observed.

## Phase 3 — Android Auto

- [ ] Add the deterministic outbound indoor-map transition to `CarMapDisplay` while preserving navigation ownership, route overlays, and Surface reconnect behavior.
- [ ] Define a host-reachable floor-selection interaction for Android Auto and validate portrait/landscape layouts in DHU.

## Phase 4 — route-data boundary

- [ ] Confirm whether AMap supplies routable indoor links from parking levels to the garage exit. If unavailable, keep guidance on the routable garage entrance/exit link while the indoor map is shown.

## Phase 1a — indoor-position source validation

- [x] Inspect the bundled AMap 11.3.300 APIs for an indoor-position provider and floor-aware fix fields.
- [x] Add a Debug-only timed indoor-fix replay with coordinate, floor, accuracy, interval, step distance, and bearing injection.
- [x] Feed replayed fixes into the phone TBT map display and indoor-floor selection while retaining raw NaviSession fixes for comparison.
- [x] Validate replay behavior in the emulator and capture DebugIndoorFix/IndoorFix/Nav/IndoorMap logs.
- [x] Add replay-only mode because the default 9m route is immediately completed by the emulator navigation engine.
- [ ] Find and integrate a real indoor positioning provider if AMap Location does not produce floor-aware live fixes for this app/API key.
- [ ] Re-plan the garage route to a genuinely farther street point before using emulator navigation to test continuous garage exit.

## 2026-12-29 update and long-route verification

- Updated main to `0c998fe` and restored local work without conflicts. The pre-update stash remains available.
- Debug unit tests, assembleDebug, and assembleRelease passed after the update.
- Restarted the emulator and DHU and started the existing NaviSession from central Beijing to Daxing airport, planned length 49,469m.
- Disabled indoor replay for the road-navigation run. Destination naming is now injectable.
- Enabled electronic-camera-limit following after NaviSession.start succeeds so its restart cleanup cannot clear the setting. Logs show fallback 20km/h followed by an SDK-reported 70km/h. This does not establish complete road-speed-limit coverage.
- DHU screenshot shows the maneuver card, host trip card, route, car arrow, and speed ring, with 48.1km remaining. Screenshot saved locally under ~/tmp/amapilot-sync-20261229/dhu-navigation.png.
- [ ] Investigate speed-ring placement in the actual DHU screenshot. The ring is next to the host card around x=380 on an 800px surface. Right-side placement has not been visually verified.
- [ ] Verify indoor floor-plan rendering on DHU separately from the road-navigation run.

## SDK car renderer migration, 2026-12-29

- CarMapPresentation now mounts AMapNaviView through its Bundle-only onCreate overload. DHU confirms this works without a phone Activity reference.
- Existing CarRouteStarter, NaviSession, NavigationManager ownership and TripPusher remain the navigation data path. The renderer does not calculate routes or start navigation.
- SDK renders the route, passed route, car marker and white maneuver arrow. Custom direction card, lanes and speed ring remain attached above it.
- Speed ring keeps its accepted right-chip-relative position and uses ring color for overspeed. Removed the numeric limit label.
- SDK camera uses automatic zoom in 12.7..19. Viewport changes update the normalized anchor to 70% of visible height.
- Debug unit tests and Debug/Release builds passed. Final lifecycle and route-preview adjustments also passed Debug/Release builds.
- Actual landscape and portrait screenshots confirm the white maneuver arrow and speed-only ring. Files are in ~/tmp/amapilot-sync-20261229/sdk-first.png and sdk-portrait-final.png.
- Landscape-to-portrait DHU shutdown emitted host onStopNavigation. Portrait navigation was restarted through the existing debug entry and verified by screenshot. Uninterrupted hot-reconnect navigation is not established by this run.
- [ ] Complete interactive camera-mode, zoom, drag/idle recovery and route-selection acceptance on the SDK renderer. Host taps did not establish camera-mode transitions in this run.
- [ ] Verify SDK renderer preferences after changing electronic-camera and day/night settings during active navigation.
- [ ] Verify indoor rendering separately. AMapNaviView indoor support remains unestablished and prior SDK experiments found it unavailable.
- [ ] Complete the entire central-Beijing-to-Daxing simulated route. Current verification covers startup and early maneuvers.

## Actionable-maneuver zoom, 2026-12-29

- Disabled SDK automatic zoom, including manual-zoom expiry and recenter paths.
- Added ManeuverZoom with stable speed-band cruise zoom levels 16/15/14/13, reusing AutoZoom.GearBox's 5s upshift and 8s downshift confirmation.
- Only directional turns, roundabouts and merges enter the approach zoom window max(500m, 30s at current speed). Straight intersections, toll gates and tunnels do not trigger zoom.
- Approach adds one zoom level and latches through the maneuver to avoid distance jitter. Consecutive turns already within the approach window retain detail.
- Targeted JVM tests and Debug/Release builds passed. Installed to the emulator with left-hand-drive preference confirmed false for car_right_hand_drive.
- Live SDK-renderer logs show zoom 16 followed by 17 on the initial left-front maneuver. Screenshot saved as lhd-maneuver-zoom.png.
- [ ] Real-car assessment of transition smoothness, cruise zoom levels and consecutive-turn behavior remains required. Long-route end-to-end verification is still pending.

## Confirmed DHU garage floor, 2026-12-29

- Fixed selectIndoorFloor. SDK 11.3.300 casts IndoorBuildingInfo to its internal runtime subclass. Constructing the public base class produced a swallowed ClassCastException and left the map on 1F.
- Floor copies now preserve the runtime class and public building metadata before changing the requested floor.
- Actual SDK activation confirms active=-3/B3. DHU screenshot garage-b3-fixed.png shows numbered parking spaces and parking labels.
- Debug and Release builds passed. Installed and verified on the left-hand-drive portrait DHU scenario.
- The displayed position and requested B3 floor are injected test samples. Automatic indoor positioning, garage routing and automatic entry/exit switching remain pending.

## Live indoor source handover, 2026-12-29

- Added a car-session AMapLocationClient for floor-aware indoor evidence. Starts/stops with the primary car session and does not replace SDK navigation GPS injection.
- Requires successful fresh location (<=5s), valid coordinates, accuracy <=50m, nonblank building ID and floor. Invalid/missing floor and silent expiry clear this provider's indoor evidence.
- Indoor MapView uses AMapLocation position and floor while evidence remains valid. Building changes discard the previous renderer. Map building mismatch or unavailable floor rejects the sample and restores the original map.
- Real evidence is labeled indoor, while debug replay retains its sample label and explicit priority.
- Debug/Release builds passed and Debug APK installed. Live indoor fields, building-ID interoperability, transition timing and indoor-navigation guidance still require real-device verification. Map rendering handover does not provide garage route calculation or inject indoor fixes into AMapNavi.
