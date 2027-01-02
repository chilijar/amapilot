# 更新日志

## [0.31.10] - 2027-01-02

### Fixed

- Keep phone SDK navigation in the resolved night map style from the initial frame, without requiring a camera-mode button press.
- Reapply phone SDK day/night map style after map loading, camera-mode recovery, and the renderer's delayed initialization window.

Validation: Debug build and unit tests passed. Android emulator testing confirmed phone browsing and phone SDK navigation night mode from a cold start without pressing the three-state camera button.

## [0.31.9] - 2027-01-02

### Changed

- Share the linear speed-based AutoZoom target between phone and Android Auto center-display navigation, replacing the previous maneuver zoom controller.
- Recalibrate the base zoom curve from 19.1 at 10 km/h to 14.5 at 110 km/h, with a decrease of 0.23 per 5 km/h. The SDK camera-lock API applies rounded integer zoom levels.
- Add fixed-density SDK map elements and app-rendered navigation labels and route traffic lights.

### Fixed

- Preserve the current camera zoom while stopped and recenter on the current position when handing navigation over to cruise mode.
- Project traffic lights onto route geometry and filter lights more than 35 meters away from the route.

Validation: Debug build and unit tests passed. Landscape DHU testing confirmed reversible day/night switching and approximately two minutes of night driving at 45 km/h, including north-up, overview, and return-to-follow camera modes. Real-car zoom smoothness and portrait and instrument-cluster night rendering remain pending validation.

## [0.31.8] - 2027-01-01

### Fixed

- Restore the 0.31.6 navigation zoom policy on the phone and Android Auto center display following real-car feedback about low-speed zoom behavior in 0.31.7.
- Restore low-speed hysteresis and maneuver-window zoom latching, with automatic zoom applied through the SDK camera lock.
- Remove fractional zoom interpolation and its temporary camera-control handoff.

Pending validation: runtime regression testing of the restored zoom behavior. Night map persistence fixes from 0.31.7 are retained.

## [0.31.7] - 2027-01-01

### Changed

- Keep city navigation zoom stable through slowing, stops, and junctions, with confirmed speed-band changes limited to one level at a time.
- Apply fractional zoom transitions on the phone and Android Auto center display, returning camera control to SDK follow after each transition.
- Align phone navigation camera protection with Android Auto, including the 30-second gesture idle window, first-click recentering, and overview and step-preview protection.
- Reduce the width of the large on-map maneuver arrow.

### Fixed

- Preserve the rendered vehicle anchor during zoom transitions and defer transitions when the session position disagrees with the SDK camera.
- Keep SDK map style and base-map day/night settings synchronized across the phone, center display, and instrument cluster.
- Restore night map rendering after phone camera mode changes and SDK camera-lock recovery.

Pending real-device validation: zoom handoff smoothness and heading changes during turns. Instrument-cluster night rendering has not received a visual regression check in this release.

## [0.31.6] - 2027-01-01

### Fixed

- Remove the extra immediate map camera update during automatic navigation zoom changes on Android Auto to reduce interference with SDK follow animations.
- Apply the vehicle camera pose before restoring SDK camera lock when switching navigation views, avoiding camera overrides after follow resumes.

Pending real-device validation: compare driving smoothness and junction arrow scale with 0.31.4 and 0.31.5.

## [0.31.5] - 2027-01-01

### Added

- Android Auto instrument cluster navigation now uses the AMap SDK navigation renderer for route and vehicle-marker rendering.

### Changed

- Android Auto camera mode switching now reseeds the SDK camera immediately when returning to follow mode and avoids repeated overview refits.
- Android Auto manual zoom now updates the SDK camera directly and returns to automatic zoom after the user idle window.
- Vehicle speed badge placement now accounts for the map logo at the lower-left edge of the host surface.
- Right-hand-drive layout is inferred from the Android Auto host viewport instead of a manual app setting.

### Fixed

- Android Auto day and night mode now switches the navigation base map explicitly on the center and cluster displays.
- Android Auto follow, north-up, and overview transitions no longer leave the SDK navigation camera on the previous framing.

## [0.31.4] - 2026-12-31

### Added

- A placeholder car marker during the no-fix window when navigation starts
  without GPS (underground garage, tunnel): base map, route, and a car arrow
  at the route origin are visible immediately, and the SDK's own marker takes
  over in the same frame the first engine fix arrives.

### Fixed

- Starting navigation in a garage no longer leaves the car screen blank until
  the first outdoor GPS fix. With no engine location the camera is now seeded
  at the route origin (the freshest trusted position, freshly qualified at
  planning time) and the lock is armed without waiting for a live fix; the
  engine's first fix takes over seamlessly. The phone screen already showed
  the last-known position and is unaffected.
- A silently dropped SDK camera lock now self-heals. The navigation ticker
  probes the vehicle's screen position against the lock anchor once per
  second and re-arms the lock after a sustained divergence, so the car marker
  can no longer advance off-screen while the camera stays behind. The phone
  screen re-asserts its camera lock once the map finishes loading.
- Car route planning waits up to 30 seconds instead of 12 before reporting
  "no route found": slow engines (first calculations can exceed 15 seconds)
  produced false failures while the progress pill was still showing.
- The car route selection screen now exposes a header back button. Pure
  touchscreen head units have no host back affordance, so cancelling route
  selection was impossible without one; rotary users trade one extra focus
  step before the first route row.

Pending real-device validation: a garage start should show map, route, and
the placeholder marker, with "pending car marker at" followed by "cleared
by first fix" in logcat; the follow-health probe should stay silent during
normal driving (repeated "SDK follow diverged" warnings would indicate a
recurring lock loss); engine warm-up duration and scrim pacing from 0.31.2
remain open.

## [0.31.3] - 2026-12-31

### Fixed

- Android Auto navigation follows the host vehicle day/night mode on the center
  display and instrument cluster. Navigation camera lock waits for the initial
  vehicle fix and stable host viewport, avoids short-lived zoom target changes,
  and ignores small anchor jitter that can interrupt SDK follow.
- Stopping navigation clears SDK-owned route overlays and hands the vehicle
  marker back to the idle renderer without leaving a stale or duplicate arrow.
- Left-hand-drive SDK vehicle anchors stay on the driver's side on wide and
  high-resolution displays while right-hand-drive layouts retain their map-pane
  alignment.

## [0.31.2] - 2026-12-30

### Fixed

- Starting phone navigation no longer jumps through a frozen route preview, a
  black frame, and a wrong-position camera before settling into guidance. The
  AMap navigation engine now initializes under a scrim that draws immediately
  (the previous screen froze for the duration of the synchronous engine
  construction), the camera is seeded to the current vehicle position at the
  follow zoom so the first car lock only nudges, and the lock zoom follows
  speed bands and maneuver windows through the same policy as the car screen
  instead of staying pinned at the SDK default. Day/night map style switching
  during navigation is restored. Pending real-device validation: engine
  warm-up duration on a real phone and scrim pacing.

## [0.31.1] - 2026-12-30

### Changed

- Phone navigation now renders its map, route, vehicle marker, and camera through
  the embedded AMap navigation view while keeping route planning and guidance in
  the app's existing navigation session. The route summary and route actions are
  available from the bottom pull-up panel.

### Fixed

- Phone navigation now preserves edge-to-edge map rendering behind the status
  and navigation bars after the AMap navigation view is initialized. The custom
  turn card remains inset below the status bar.

## [0.31.0] - 2026-12-28

### Added

- Indoor floor plans for covered malls and underground garages on the phone
  browse map, with a floor picker on the left edge of the screen. The AMap SDK
  never renders indoor maps unless explicitly enabled, so this arms the indoor
  layer on the shared map instance and replaces the SDK built-in floor widget
  with the app's own picker. Coverage depends on what AutoNavi has surveyed
  (the emulator check used Beijing apm, B3 through 6F). Floor selection is
  manual by design: GPS carries no floor information underground.

### Fixed

- Navigation survives an Android Auto hard reconnect. A rebuilt navigation
  screen now re-declares navigation ownership to the host on its first tick,
  restoring the trip-card close button and the cluster/HUD trip stream after
  the host rebinds, after a hard disconnect, or when the phone starts
  navigating before the car connects.

### Still to check on a real car

- Whether the indoor evaluation lights up during navigation and cruise once
  the location layer has been armed by a short FOLLOW window. The SDK never
  evaluates indoor buildings on a map that has only ever been in SHOW mode;
  the integration plan for the driving screens is documented in AGENTS.md.
- Whether the engine keeps streaming locations inside an underground garage
  (dead reckoning); this decides the indoor trigger condition for the driving
  screens and the garage navigation route.
- The reconnect fix above (host trip-card close and cluster/HUD stream after
  a hard disconnect while navigating).

## [0.30.6] - 2026-12-23

### Added

- A persistent right-hand-drive layout setting in the phone and Android Auto
  settings. It reverses the navigation toolbar action order and adapts the
  app's turn card and speed indicator to the available map area. The Android
  Auto host still controls the placement of its native controls.
- Instrument cluster maps can handle host scale callbacks independently of
  the center display and resume automatic zoom after 30 seconds of inactivity.

### Fixed

- The Android Auto turn card stays visible when the app launcher moves the
  map into a narrow side pane. In the right-hand-drive media split, the turn
  card follows both edges of the host trip card when its bounds are available.

- Cruise mode on the phone and Android Auto cycles between follow and
  north-up. Route overview is available only during navigation.
- The instrument cluster map now shows traveled route segments in gray
  and the remaining route in blue.

### Changed

- The camera button restores the current view after manual panning or
  zooming before advancing to the next view. Android Auto preserves a
  manually adjusted overview when the visible map area changes.
- My Places is pinned above recent destinations on the Android Auto
  search home screen.

### Still to check on a real car

- Right-hand-drive and launcher-side map layouts on the 2792 × 776 head unit.
- Whether the Android Auto host maps instrument cluster zoom keys to an app
  scale callback. DHU 2.1 delivered the keys to the host but did not trigger
  the callback.

## [0.30.5] - 2026-12-21

### Fixed

- Android Auto map panning carries each gesture delta forward from the last
  requested camera position, reducing lost movement during fast swipes.
- Car route planning can start from the recent position shown by the car
  marker, or a recent phone location, when a precise live fix is unavailable.
  Route confirmation still checks for movement away from the planning origin.
- The Android Auto turn card aligns with both edges of the host trip card,
  accounting for left-side map controls when their inset is available.

### Changed

- Increased car map label size and calibrated it against display text density
  when initializing the map, compensating for the map rendering scale.
- Route selection graphics are prepared off the main thread, and diagnostics
  distinguish location wait, SDK routing, and route preparation time.

### Still to check on a real car

- Panning and label readability on ChairPlay, and route planning while parked
  with intermittent positioning.

## [0.30.4] - 2026-12-20

### Fixed

- Android Auto plans routes from search results while cruise or guidance is
  still active. Navigation starts only after a valid route is available, and
  the trip card starts with the selected route's distance and travel time.
- Route planning requires a fresh starting position. If the car has moved too
  far from that position by the time a route is confirmed, the app calculates
  again from the current position.

### Changed

- Cruise, navigation, and car route planning share location freshness and
  coordinate conversion rules. Cruise and navigation share wheel-speed priority
  and parking display logic while retaining their respective fallback sources.

### Still to check on a real car

- Time from selecting a search result to seeing routes, and the starting point
  when transitioning from cruise to navigation.

## [0.30.3] - 2026-12-20

### Fixed

- Android Auto calculates alternatives from the current position without
  changing active guidance when the route picker opens. Previewing a route or
  backing out keeps the current route.
- The route picker shows the current route's remaining distance and time and
  merges matching alternatives into it. Recommended alternatives are labeled
  without being preselected. Confirming an alternative starts the chosen route.

### Still to check on a real car

- Guidance continuity after confirming a route switch during live navigation.

## [0.30.2] - 2026-12-19

### Fixed

- Dragging the Android Auto navigation map follows the gesture direction and
  preserves the current map tilt and heading.
- After Android Auto reconnects, cruise ignores expired locations. A fresh,
  precise GPS fix can correct a large position error even when the car is stopped.
- Cruise applies the same stop detection to the car speed feed and the GPS
  fallback. A car speed reading below 4 km/h for two seconds displays as zero;
  readings at or above 4 km/h are shown again immediately.
- Opening route selection during Android Auto navigation recalculates from the
  current position and refreshes the map, distances, and travel times when the
  results arrive. Returning without selecting can leave the recalculated route
  active.

### Still to check on a real car

- Cruise positioning after reconnecting a wireless adapter and the speed source
  used when the car is stopped.

## [0.30.1] - 2026-12-15

### Fixed

- Android Auto refits route previews and numbered callouts when the host opens
  or closes the media panel, using the remaining visible map area.
- Recentering after dragging the navigation map cancels the previous camera
  animation and restores the normal follow position without repeated bounce.
- During a confirmed stop, the car map holds the vehicle marker position,
  heading, and camera framing until driving resumes.
- Starting navigation from cruise captures the current car position before
  stopping cruise. Fallback GPS coordinates are converted to the map's coordinate
  system before route planning.
- The zoom buttons work during navigation. Repeated presses accumulate, and
  manual zoom is held for 30 seconds before automatic zoom resumes.

### Still to check on a real car

- Map stability at stops and the cruise-to-navigation position handoff on
  parallel or stacked roads.

## [0.30.0] - 2026-12-14

### Changed

- Phone cruise and turn-by-turn navigation share one driving map, so switching
  modes keeps the map mounted and swaps the relevant overlays.
- Phone and Android Auto route cards show numbered routes and compact distance
  and toll details. Free routes omit the toll. Place search results show
  straight-line distance from the current location when available.
- Android Auto shows all route alternatives without preselecting one. Touch or
  press a route row once to preview it without moving the map, then activate the
  same row again to confirm.
- Android Auto route previews draw shared segments once and place numbered
  callouts near distinctive branches. Map framing adapts to the available area
  and display density, including the space below the route list on portrait
  screens.

### Fixed

- Android Auto starts preparing the map as soon as the fast startup path receives
  a surface, and keeps 3D buildings visible when automatic cruise starts.

### Still to check on hardware

- Phone map continuity when arriving and returning to cruise, and Android Auto
  cold-start time, physical rotary controls, and cruise positioning on a real car.
- The 2560×1440 DHU session disconnected before delivering a map surface, so
  route selection at that resolution remains unverified.

## [0.29.0] - 2026-12-14

### Changed

- Phone navigation and cruise keep the vehicle marker anchored in the visible
  map area as the camera zooms. Follow, recenter and overview transitions are
  coordinated to avoid competing camera animations.
- Android Auto uses a simpler driving map, scales lane guidance to the available
  width, and keeps the speed badge clear of the map attribution. Guidance and
  visibility transitions are less pronounced.
- Added timing logs for instrument cluster startup and surface reattachment.

### Fixed

- Android Auto cruise follows received fixes without straight-line prediction
  between them, reducing forward/backward jumps and drift on bends. The app
  prefers AMap's cruise position and waits for stable updates before switching
  back from system GPS.
- After a confirmed stop, Android Auto cruise holds the displayed position and
  heading. Brief low-speed readings no longer pull the camera into parked zoom.

### Still to check on a real car

- Cruise position and heading during stop-and-go driving, and road matching on
  bends, parallel roads and stacked expressways.

## [0.28.0] - 2026-12-12

### Added

- Route corners are drawn with a uniform small arc on the phone, the car
  screen, the instrument cluster and the route preview, so a turn no longer
  ends in a hard angle.
- Navigation speed prefers the car speedometer over the engine speed, as
  cruise mode already did. Phone-only navigation is unchanged.
- Emulator navigation can be slowed down and paused while running
  (`amapilot_emu_speed`, `amapilot_emu_pause`), which makes it possible to
  stop before a junction and check the route geometry.

### Changed

- Maneuver distances on turn cards, in concise guidance and on the trip push
  now count down to the stop line instead of the middle of the junction. The
  lead is 15 m by default and grows where the route starts turning before the
  maneuver point, about 60 m at a large junction.
- The car overview fits the route from the current position to the
  destination instead of the whole route, and refits while driving once the
  remaining distance halves.
- After a pan or a pinch the map stays where the driver put it until the
  recenter button is pressed or 30 seconds pass without input. The manual
  zoom hold was 15 seconds. This applies to the car map and to the phone TBT
  and cruise screens.

### Fixed

- A parked car no longer shows a creeping 2-5 km/h or a jittering position:
  the speed is set to zero and the position is held while the car is stopped.
- Car screen in portrait: the map is re-laid out from the real surface size
  after a resolution change, and the speed badge, trip card and button row
  stay clear of the media cards at the bottom.
- `scripts/dhu-connect.sh` no longer exits silently when the Android Auto
  8.1 apk is not installed.

### Still to check on a real car

- Speed zeroing and position hold while parked.
- The camera staying put after a pan or a pinch.
- The stop line lead: whether the countdown reaches zero at the stop line,
  especially at large junctions.

## [0.21.0] - 2026-11-25

### 新增

- **地图选点与地点卡（手机端，Google Maps 式探索链）**：底图 POI 图标点击
  （`setOnPOIClickListener`+`setTouchPoiEnable`）或长按任意处选点（逆地理
  `regeoPoint` 回填名称/地址，失败坐标降级）→ 底部**地点卡**：名称/地址/
  距我距离 + 周边分类 chip（加油站/充电桩/停车场/洗手间/餐厅，与车机
  「附近」屏共用 `NEARBY_CATEGORIES` 基集）+ 关键词搜周边 + 通栏大按钮
  〔开始导航〕（进多路线选择，保留选路步骤）
- **周边探索链**：chip/关键词以焦点为中心检索（联想/检索/距离排序基准
  切换），结果点击**换焦点**弹新地点卡（可继续搜周边或导航，不记导航
  历史一一浏览意图与导航意图分离）
- **搜索选点统一进地点卡**：普通搜索的结果/联想/历史行点击不再直接跳
  路线编辑，先进地点卡"看地点再导航"（巡航中保持直接转导航少一拍）
- **地点卡返回语义按来源区分**：搜索选点的卡 back = 回搜索列表换选
  （草稿与联想保留）；底图 POI 点击/长按/探索换焦点的卡 back = 收卡
  回地图、相机不动（不回中，回中由定位 FAB 承担）；系统返回键接管
  地点卡（此前会直接退出 app）
- **搜索基准 = 地图视野中心**：打开搜索瞬间快照共享 MapHolder 相机目标，
  联想偏置/POI 检索/距离排序/城市限定围绕显示区域优化（拖图到朱家角
  搜停车场全量返回青浦区结果；巡航态视野≈车位置同样成立）；静默切换
  无提示（Google Maps 同款），引擎未就绪回退 GPS 位置

### 修复

- 地点卡〔开始导航〕按钮补 `navigationBarsPadding`——此前按钮落进手势
  导航条区域，点按被系统吞（模拟器实测发现）
- 系统返回键关搜索覆盖层时同步清探索态（`exploreCenter` 残留会让下次
  普通搜索误入换焦点模式）

## [0.20.0] - 2026-11-25

### 新增

- **车机跟随相机沿路线外推（`RouteFollowGeom`）**：外推目标从"沿 bearing
  直线"改为"投影到路线弧长 → 沿折线前推 `v×age` → 插值坐标"——弯道结构性
  不切角、不冲出路面（滴滴导航"绑路点投影+插值"、高德官方平滑移动 demo
  同思路）；偏线 >60m（重算窗口）/巡航无路线自动回退直线外推。窗口化投影
  复用灰线的掉头段防吸对向逻辑
- **车机 3D 俯仰角系统**：默认 70°（贴地+天际线，"道路向远端延伸"纵深感
  成立；55/65/70 三档模拟器实测后定稿）；**低速临近机动坡道上抬回 55°**
  （与 AutoZoom 机动拉近同带：500m 起坡、100m 满格，× ≤30km/h 速度门——
  低速看路口几何、高速通过保持贴地）。调试覆盖：
  `adb shell settings put global amapilot_car_tilt <30..70>`（10s 缓存）
- **跟随动画 A/B 开关**：`adb shell settings put global
  amapilot_follow_anim_ms <50..5000>`（默认 250ms=帧周期；真机验证 1s
  长动画是否脉动 = AMap animateCamera 曲线非线性假设的证伪通道）
- `follow:` 每帧诊断日志（外推源/速度/位移帽/锚龄/平滑残差，验证期保留）

### 修复

- **车机行驶顿挫与位置过冲（三连根因，模拟器全链验证）**：
  ① 显示位平滑器恒速吸收系数 0.5→1.0——吸收容量低于目标前进速度时
  （>29km/h）残差单调累积到 snap 阈值 = 周期性 60m 顿挫（实测 47km/h
  err 38→57m 发散；修复后全程 0-2.5m 锁定）；② 相机动画时长 400ms→
  250ms（=帧周期）——超过帧周期会在减速曲线 ~62% 处重启 = 4Hz 速度
  脉动；③ 外推速度上限 = min(NaviInfo 状态速度, fix 间位移速度×1.25+1)，
  锚龄帽 2.5s→1.5s——急刹时状态速度滞后 ≤1s 不再按旧速度前推（过冲
  主根因），断流不多飞；急刹收敛实测 err 3.8→0.0m 恒速 1s 干净归零
- **箭头 250ms 步进**：marker 位置改经 `TranslateAnimation +
  LinearInterpolator` 引擎侧线性插值（marker 动画可选插值器、相机
  animateCamera 不可——二者唯一曲线控制差）
- 航向中值窗 3s→2s、步进帽 20°/s→32°/s：城市弯道实际角速度 ~36°/s，
  旧参数弯中旋转滞后出弯甩尾
- 灰线重绘节流：边界推进 <1m 且 1s 内已画过则跳过（4Hz 帧下 setPoints
  整表重建的空转）
- 稳态短路：停车/等灯时目标未变不重发相机动画、不重贴箭头

### 测试

- `RouteFollowGeomTest`（7 例）：段内插值、终点夹取、偏线阈值、L 形
  弯道沿折线不切角、掉头窗口排除回程段、空路线兜底

## [0.19.1] - 2026-11-24

### 新增

- **机动/路程距离报告梯级取整（`naviRoundMeters`，对齐 Google Maps 报告
  方式）**：精确值"243 米"观感怪 → 统一 floor 到梯级（`<100m` 10 米档 /
  `<1km` 50 米档 / `<10km` 百米档一位小数公里 / `≥10km` 整公里；`<10m`
  保留精确）。转向卡/路程卡/步骤列表与简洁播报（`GuidanceController`）
  单一来源同梯级，口播"200米后左转"与卡片一致。依据：10 米档 = OsmAnd
  对齐主流导航的官方实现（issue #4766）；50/100 米档与一位小数公里为
  Google Maps 广泛观察值；floor-vs-nearest 无权威公开记录，取 floor =
  倒计时语义（显示恒 ≤ 实际剩余，不虚报更远的机动）

### 修复

- **车机移动顿挫（相机跟随 250ms 外推帧）**：引擎/系统位置流 ~1Hz，
  相机逐拍跳台阶 + 1s 长动画打断重启的曲线脉动 = 行驶中地图一顿一顿。
  现行 `NavigationScreen` ticker 250ms 一帧，帧间 **dead reckoning** 外推
  （fix 坐标变化 = 新锚点，外推距离 = 速度 × 锚龄沿航向前推；上限 2.5s
  防引擎停更飞车；低速 <1m/s 或航向无效不外推）；相机动画 1000ms →
  400ms 短 glide；帧率相关常量全部时间归一（航向逼近 20°/s、zoom 逼近
  0.2/s、bearing 中值滤波窗口 3s = 12 帧、宿主卡重发 5s、Surface 重试
  10s——观感速率与原 1Hz 一致）。Google Maps 同思路（1Hz fix + 外推插值）
- **停车切全览箭头方向与车头不一致（2026-11）**：三级航向兜底链的末级
  落在 `cam.bearing`——全览/北向上态相机 bearing 恒 0，停车后航向源
  归 0 + 3s 中值窗口排干 + 无位移可推 → 箭头甩向正北；且静止时 GPS
  接收机 bearing 输出漂移/归 0 行为不定（"有时"错的随机来源）。修复：
  末级兜底改 **sticky 保持最近解算航向**（`lastHeading`）；GPS 航向
  仅 >5km/h 采信（`roadBearing` 引擎路匹配值停车稳定，不受限）；巡航
  合成位置 bearing 仅 >1.4m/s 同步。中值滤波条件放宽为"窗口内有有效值
  即取"（单有效值 = 窗口内 sticky 延续）
- **真机巡航"车速恒 0 + 卡顿较多"（与导航态表现不一致的根因）**：
  - v11 引擎 GPS 不随 `startNavi` 隐式启动的约束只修了导航（`NaviSession`），
    巡航（CRUISE）漏补 → 引擎位置流/NaviInfo 全哑：速度独家依赖的
    `onNaviInfoUpdate` 永不到达 = 车速恒 0；位置只剩系统 GPS 多 provider
    原始 1Hz 流驱动（network fix 误差数十~数百米与 GPS 交错写入 = 箭头/
    相机来回跳，无路匹配逐拍跳步 = 观感卡顿）
  - 修复（`CruiseSession`）：① start 后显式 `startGPS()` 恢复引擎路匹配
    平滑位置流（与导航态同链路）；② `_location` 双写仲裁——引擎流 3s 内
    活跃则系统 GPS 让位（防双写交替跳），停更才由系统 GPS 兜底；③ 速度
    单源化：真机独家系统 GPS（m/s×3.6，单位确定；过期 seed fix 的旧速度
    被新鲜度守卫过滤），EMULATOR 路径保持 NaviInfo；④ 兜底路径精定位
    （gps/fused）活跃 15s 内忽略 network 粗定位 fix；⑤ 两会话 `stop()` 补
    `stopGPS()` 对称回收（v11 引擎 GPS 不随 stopNavi 自收——停车挂车机
    连接/会话结束后不空转；到达自动巡航与车机发起导航的交接时序已核安全）

## [0.19.0] - 2026-11-24

### 新增

- **导航自适应缩放（手机/车机单一来源 `AutoZoom`）**：
  - 速度基线：`18.5 − 1.2·log₂(max(v,8)/10)`，夹 [13, 18.5]（低速上限
    调参史 17.5→16→18.5：当年"过近"否决是 VD 密度未对齐伪影，密度对齐
    后恢复放大）
  - 机动拉近（**纯距离**，不含速度变量）：距下一机动 ≤500m 线性拉近、
    ≤100m 满格 +1.6 级，上限 19.1；静止在机动跟前也自然全拉
  - 手机 TBT 从固定 zoom 16 接入同曲线同平滑（跟随拍逐步逼近 0.2/拍）
- **车机右竖排避让宽度换车自适应**：模型保守 64px 起步，宿主 rail 显示时
  经可见区右内缩**自学习真实宽度**（只增不减，[76,150) 区间采纳）；车速环
  加大到 56dp 与 chip 视觉同量级、锚定 rail 几何右下位
- 左后方/右后方（急转）机动按普通左/右转渲染与播报（用户定稿）
- 车道图标加粗加大：杆 2→2.6px、手机 20→24dp、车机 16→19dp
- 模拟器可强制 GPS 实驱导航联调：`adb shell settings put global
  amapilot_force_gps_navi 1`（配合 `adb emu geo fix` 沿线变速注入验证
  缩放/相机响应；还原设 0）

### 修复

- **手机 TBT 北向/全览态车箭头反向 180°**：billboard marker 的
  rotateAngle 是逆时针语义，直接赋顺时针罗盘 bearing 导致箭头背向行驶
  方向（东行车箭头指西）；取负模 360 修复
- `scripts/dhu-shot-inspect.py`：纯 Python PNG 探针（vision subagent
  flash 版偶发失灵时的截图几何兜底：ASCII 粗览/区域放大/亮字簇定位）

## [0.18.2] - 2026-11-22

### 修复

- **导航中换路线的起点错误与引导冻结（v11 引擎三原语实验终局定稿）**：
  - 旧实现 `selectRouteId` 导航中返回成功但引导流从不切换——旧路线数据被
    归属过滤全部丢弃，表现为换路后起点仍是原始出发点、行程数字冻结
  - 备选原语 `selectMainPathID` 实验证实为"单拍陷阱"：发出一拍正确数据后
    引擎引导流永久停止（车在走、地图前进、转向/剩余数字全冻）——无论在
    原点锚定还是车位锚定的路线集合上都一样
  - **换路现在走 `recalculate`（从当前位置重算）**——唯一保持引导流存活的
    通道：起点重锚车位、机动与剩余量车相对持续更新；换路后面板路线卡
    自动刷新为**车位锚定的真实选项**（旧面板的"第三条路"可能从当前位置
    已不可达 = 点不到的深层原因）
  - 防换了个寂寞：重算结果与当前路线几乎相同或可选项不足时，自动轮换
    一档策略再算一次，保证"换"有可见变化
  - 附带修复：路线卡 pager 的吸附页回声（一次点击触发两次切换）
- **车机选路屏"路线被面板遮住/取景不基于当前位置"（四层修复）**：
  - 导航中选路的全览取景按**车位截断**路线几何（引擎 coordList 保持原始
    起点全程，不截断会把已走段框进画面）
  - 取景改为**按可见区（侧栏面板右侧）手动拟合** + 投影实测校准缩放
    （引擎 newLatLngBounds 只按全表面拟合、其内部密度约定与标准公式差
    ~1.76×），包围盒中心直接锚定可见区中心——两侧留边对称、终点进入画面
  - 预导航选路的三处时序竞态（select 先于地图引擎加载时面板开了但图形/
    取景永不出现）
  - **车机地图渲染冻结**：手机在车连辅助态回到前台时不再占用双引擎串行
    渲染锁（AA 投影层不触发 onPause 归还 = 车机永久空灰底）
- **实机 Android Auto 三个真 bug**：上车连接瞬间导航被误停（交棒守卫补
  会话级信号）；选路全览被空闲 GPS 相机锚定每 10s 踩踏回街道级；全新
  安装经分享入口启动必崩（隐私门槛前置）

### 变更

- 选路面板撤销列表末尾「取消」行与顶栏 APP_ICON 占位钮（宿主返回通道
  承担取消；MapWithContentTemplate 无"≥1 动作"强制，占位为历史误传）

## [0.18.1] - 2026-11-22

### 修复

- **车道条高亮在机动点路口卡在直行（四轮实车/模拟器反馈收敛，架构性修复）**：
  - 旧判据"当前 step 剩余 link 数 ≥2 = 途中路口"不可靠（长 step 计数恒大、
    curLink 索引偏移、step 尾部路口内部 link 三重脆弱），换距离判定——引擎
    `curLinkRetainDistance`（距最近路口）与 `curStepRetainDistance`（距机动
    完成点）之差按机动类型分档容差（转向 70m / 掉头 140m，掉头环实测 73m）
  - **主信号改引擎逐车道推荐**（`AMapLaneInfo.isRecommended`，路口作用域、
    不受机动远近干扰）：推荐车道整箭头高亮；机动点路口且车道含机动方向时
    仅高亮机动分支（保留复合箭头两色与 45° 分叉精修）
  - **借道机动形态**（窄路单条[直+右]车道组配左转机动，路面不画左转箭头）：
    车道条照常显示但全灰不高亮——显示真实路面车道，是否借道由用户判断
- **上车连接瞬间导航被误停**（实机 AA 实测）：手机切"已连接车机"辅助态的
  同一拍 TBT 销毁，而交棒守卫只查车机 Surface 级标志（晚 ~8s 到位）→ 导航
  被停、车机屏停留空闲态无路线无转向卡；守卫补会话级 `carConnected` 双信号
- **选路屏无全览取景**（实机+DHU 实测）：空闲态 GPS 相机锚定的守卫漏了
  预导航选路态（导航/巡航均未激活），每 10s 一拍把全览相机拽回车位街道级并
  打断 refit 动画——4km 路线全在视口外，观感即"选路不全屏/无路线图形"
- **全新安装分享入口必崩**（实机实测）：未同意隐私政策时分享直达
  `AMapNavi.getInstance` 抛隐私异常杀进程；隐私弹窗前置到分享流程

### 变更

- **选路面板撤销列表末尾「取消」行**（用户定稿）：宿主返回通道（左上返回
  箭头/实体返回键/旋钮 dpad back）语义完整且不占列表位，第 3 条路线副行
  不再被挤到折叠线下

## [0.18.0] - 2026-11-20

### 新增

- **配置备份（加密导出/导入）**：设置页「配置备份」卡将 设置项、高德 Key、
  收藏、地点历史 导出为 `.amapilot` 文本文件（AES-256-GCM 加密，密钥 app
  内置派生、**无需口令**，文件管理器/接收方无法明文读出；GCM 认证保证被改/
  损坏的备份导入时显式报错、零写入）。导入为静默合并语义：备份中有的项覆盖
  本机、缺失的保持原值；损坏的收藏/历史段自动跳过不冲掉本机数据
- **首启引导页支持导入备份（换机捷径）**：隐私弹窗后的 key 引导页新增
  「导入配置」——旧机备份带 key 时一步完成迁移直接进地图，免走
  SHA1→控制台→粘贴三步；备份无 key 则留在引导页继续手动配置
- **导入后收藏有效性核查**：对导入的收藏逐条以"名称 + 原坐标周边回搜"验证
  （最多 20 条控配额），仅当原位置附近确已搜不到该名称地点才弹一次窗、按行
  只列地名；搜索失败（无网/无 key）视为未知不报，全部有效零打扰

### 修复

- **车机选路屏"必须按两下、默认焦点在返回"**：三个叠加根因一并修——
  commitPreNav 后自动重开选路屏的旧"决策视图"逻辑删除（选完又弹回）；
  header BACK 钮撤掉（抢旋钮初始焦点，现初始焦点落首行=路线1，触摸取消
  改为列表末行「取消」）；行改逐行 setOnClickListener（单击必触发，radio
  选中语义下点已选中的默认行不派发）
- **车机导航箭头被路线盖住**：v11 覆盖物 zIndex 统一排序，路线/路况/灰线
  显式 10~12 而箭头 marker 用默认值被压住；箭头升至 999，终点/途经点 pin
  同步抬到线上方
- **车机已走灰线"一段一段跳、不跟当前进度"**：边界原由引擎剩余里程驱动
  （离散台阶式刷新）；改为 GPS 位置向路线弧长**窗口化投影**为主（连续、
  与箭头同源；±250m 弧长窗口消除掉头段全局投影的对向误吸），引擎里程降为
  偏离路线时兜底，统一棘轮（只进不退+速度帽）压噪声
- **存量崩溃隐患**：`AmapKey.sha1Hex` 在 API 26/27 设备调用 28+ 接口会崩
  （补显式 SDK 分支）；分享页"已连接车机"文案直读 StateFlow 不随连接刷新
  （改 collectAsState）

## [0.17.2] - 2026-11-19

### 修复

- **分享路径幽灵导航（导航中但路程/时间 0/0，手机车机同显）**：三个叠加根因
  一并修复——① key 注入原只挂 MainActivity/车机 Service 两个入口，分享 intent
  经 ShareReceiveActivity 冷启动进程时全进程无 key 注入（Release 零内置 key）
  → 算路云鉴权必败；bootstrap（隐私 → setApiKey → 重注入）收敛到
  `Application.onCreate` 覆盖全入口；② 算路起点只取 GPS lastKnown（室内无 fix
  恒 null）→ 不算路直接 start；补网络定位 + 系统融合兜底；③ v11 引擎不会在迟
  到算路后自行起导航（旧"引擎容忍先 start 后算路"观察不成立）→ 新增
  `naviRunning` 标记：算路成功回调补 startNavi、悬空态算路失败立即收会话，UI
  不再挂 0/0
- **车机宿主行程卡冻在快照值**：复合行程卡（距离/时间）仅模板态切换时重建，
  导航启动后零值窗口内连车机会冻住 0/0（手机端实时）；导航中低频（5s）重发
  模板跟随状态
- **崩溃循环自救误清 key**（1002 迷案根因）：单次启动失败（8s 内手动 force-stop/
  系统回收 + 30s 内重启）即清自定义 key 并 toast「已恢复内置 key」——Release 零
  内置 key 下是假承诺（清后 = 零 key = 搜索全 1002）；改连续两次失败才触发，且
  Release 清除后重置引导跳过标记 → 下次启动进 key 配置引导（闭环自救）；探针
  失败对话框文案按有无内置 key 区分

## [0.17.1] - 2026-11-19

### 修复

- **车机 "unexpected error"（AA 自动升级 18 后 Play 用户集体触发）**：AA 18
  （18.0.664264）删除 `android.car.permission.TEMPLATE_RENDERER` 权限声明，而该
  权限是 release 包空白名单 HostValidator 的唯一放行通道（库 `validateHost` 第 4
  闸门），删除后四闸门全灭 → `Unrecognized host` 拒绑 → 车机屏 "unexpected
  error"；release 分支改带库自带 `hosts_allowlist_sample` 白名单（覆盖
  gearhead/AEOS 宿主证书谱系，含 AA 18 当前谱系首证书）。debug 包走 ALLOW_ALL
  故此前一切调试未暴露；真机（Play AA 18）+ DHU 2.0 定根因并验证修复（车机屏
  恢复自绘地图巡航态）

## [0.17.0] - 2026-11-19

### 变更

- **高德 key 改为用户自持（key 架构 B）**：Release 产物不再内置开发者 key，GitHub
  Release 与 Play 渠道统一——用户在高德开放平台以自己的身份申请 key（免费，约
  5 分钟），直接与高德缔约、使用自己的免费配额，不再共享开发者配额（此前
  Release 侧载用户与开发者共享 3 QPS 搜索配额，多人使用互相挤兑退避）。首次
  启动新增配置引导页：复制安装包签名 SHA1 → 高德控制台创建 Android key（包名
  com.amapilot + SHA1 绑定）→ 粘贴保存重启生效；可跳过，之后随时到
  「设置 → 高德 Key」配置（鉴权探针在 key 无效/配额超限时给出指引）。本地构建
  仍可经 local.properties 注入 key 开箱即用；设置页 key 卡文案随内置 key 有无
  动态切换

### 文档

- **新增开源合规审计报告**（`docs/OPEN_SOURCE_COMPLIANCE.md`）：依赖许可矩阵、
  GPL-3.0 × 专有 SDK 冲突处置路线、高德/百度平台条款对比、key 架构与责任主体
  分析（本变更的决策依据）
- 清理 docs 下过时文件：模拟器验证截图、车道图标设计过程稿、AA 设计期参照图
  共 80 个（git 历史可找回）
- 修正 AGENTS.md 构建环境 JDK 路径（conda 环境 `amapilot-dev/lib/jvm`，此前
  记录的路径在本机不存在）

## [0.16.2] - 2026-11-19

### 变更

- **高德 SDK 二进制移出仓库**（合规，对构建产物零影响）：vendored 的 jar + 7 个
  arm64 .so 移出 git 跟踪（高德服务协议 4.12.8 禁止使他人可获得开发包）；本地/CI
  构建改由 `scripts/fetch-amap-sdk.sh` 从官网直链拉取，zip + 文件级 md5 双重 pin
  锁版本，落位文件与原 vendored 版 bit 一致；CI 新增 `setup-sdk` composite
  action（cache 按 zip md5 作 key + 幂等脚本）；README 自建指南补「获取高德 SDK」
  步骤。git 历史残留清理（filter-repo）为后续单独事项
- **新增开源合规审计报告**（`docs/OPEN_SOURCE_COMPLIANCE.md`）：依赖许可矩阵、
  GPL-3.0 × 专有 SDK 冲突分析与处置路线（P0-2 待决策）、高德/百度平台条款对比
  （换 SDK 路线否决依据）

## [0.16.1] - 2026-11-19

### 修复

- **设置卡 SHA1 取真签名证书**：Play 签名包上 `apkContentsSigners` 首项实测为
  Source Stamp 附加证书（BF:9F…），真值（apksigner 验签）= 01F3…；按错值注册控制台
  绑定致搜索 1008（INVALID_USER_SCODE 签名三元组不匹配）。改取
  `signingCertificateHistory` 首项
- **探针补 1008 → KeyInvalid 映射**：此前 1008 落 else=Ok，错绑期间显示"上次校验：通过"假阴性
- **搜索 QPS 闸门**（控制台实测上限 3 QPS）：全搜索类请求 ≥350ms 间隔排队、1008 退避
  1s 重试一次、联想防抖 500ms 且 ≥2 字

## [0.16.0] - 2026-11-19

### 变更

- **高德 SDK 换官网一体包 v11**（Navi/3DMap 11.3.100 + Search 9.8.1 + Location 11.3.101，
  2026-09-24）：jar 与 7 个 arm64 .so vendored 入库，替换 Maven `navi-3dmap` 10.0.800 /
  `search`（停更 2024-08、仅 4KB 对齐，16KB 页设备 dlopen 必失败）；16KB 对齐闭环
- **隐私合规全模块注入**（`AmapPrivacy.assert`）：maps/navi、search、location 三套独立
  隐私静态统一在每个进程入口与同意回调重注入；修复搜索抛隐私异常、v11 引擎位置流冻死
- **v11 引擎 GPS 显式启动**：v11 不再随 startNavi 隐式 startGPS（真机位置流冻死根因）
- **搜索语义与交互**：主搜索逆地理城市限定恢复全城语义（v11 带位置距离排序退化为
  周边搜）；联想直选具体 POI；联想/结果/历史行收藏钮；回车提交搜索；改词清旧结果；
  手机选点入共享历史（id 语义全链路对齐）
- **沿途搜索 = 路线走廊**：剩余路线 4 采样点并行搜索按路线序合并；为添加途经点唯一
  入口（TBT 面板更名换图标），管理行仅存在途经点时显示；类别不预选
- **车机同源修复**：主搜索/附近/中继 loc 兜底链与城市限定

### 备注

- path 级 remain 虚高 ~500 倍仅模拟器复现（EMULATOR 模式），真机 GPS 模式实测正常，
  继续观察

## [0.12.1] - 2026-11-16

### 修复

- **车机断开释放手机辅助态（Bug C）**：传输丢失时宿主只派 ON_PAUSE/ON_STOP 并保留会话等重连，ON_DESTROY 与 Service.onDestroy 均不达；辅助态 `carConnected` 原挂 destroy 链 = 真车断开后卡"已连接"。改为 ON_STOP 复位 / ON_START 恢复；DHU 断连与真车传输丢失同构，回归实测 quit 后 ~1s 释放

## [0.12.0] - 2026-11-16

### 变更

- **车机音频播报三级屏**：设置音频入口改菜单级 [播报模式 ›][播报内容 ›]；模式三档 radio（播报/警报/静音 = 三开关组合写），内容三 checkbox（转向/电子眼/限速）；即存即关、与手机设置页同源 Prefs、`VoiceSpeaker` 实时读取
- **选路改 pushed 屏**（`CarRouteSelectScreen`）：宿主把 back 键/旋钮 dpad back 映射为 pop 栈顶屏，根屏态 back 直接退出会话导致选路无法返回；改后预导航 back 回地点选择页、导航中回地图；提交/路线直选经钩子 pop
- **空闲顶栏 = 真搜索钮**（替代 APP_ICON 占位）；右竖排三态统一 [zoom+][zoom−][相机三态 toggle]（纵列最下，含全览/回正 = 唯一居中类控件；独立回正钮与全览自绘浮钮删除）
- **宿主复合行程卡回退启用**（`hostTripCard=true`）：宿主卡管数据 + 自带 ✕（旋钮可焦）；自绘整卡四钮仅兜底

### 修复

- **行程卡 ✕ 真停导航**：注册 `NavigationManagerCallback.onStopNavigation` 并同步 `navigationStarted()/navigationEnded()`（库内 `mIsNavigating` 闸门）；此前宿主 ✕ 只消宿主卡、引擎导航继续跑
- **周期性横跳 glitch**：宿主右竖排 hide/show ~10s 振荡致 `onVisibleAreaChanged` 右内缩 76↔0、取景中心每周期横摆 38px+280ms 动画；右内缩加 150px 阈值只认真侧面板
- **冷启动 app→host dispatch 永久死 = 宿主双 bind**：冷启动宿主连发两次 `onAppCreate`，第二次 `setCarHost` 清掉健康 IAppHost 缓存；宿主仅对双 controller 之一注册 AppHost 时 IAppHost 层 dispatch 全抛（宿主模板屏全哑、地图看似正常）。新增 `HostDispatchHealer`：init 备份健康 binder、探针死即回写原地恢复
- AnimatedVisibility exit-recompose NPE（转向卡退场崩溃）

## [0.11.0] - 2026-11-10

### 变更

- **车道复合方向图标**：车道抽屉不再把组合车道压成单一方向箭头，改为按 `backgroundLane` 的方向集合显示复合字形，所有车道格统一 **20dp 等宽**：
  - 直行+左转 / 直行+右转：官方 Material `fork_left` / `fork_right`
  - 左转+右转：平滑 Y 形（2px 描边臂，半径 5 收进主杆，中心无窄缝）
  - 直行+掉头 / 直行+右掉头：直行箭头 + 大 U 环（环右腿与直行杆对齐，2px 粗细一致）
  - 直行+左转+右转：在「左+右」平滑 Y 上增加 Material 直行箭头，三个方向共用中央主杆
  - 左转+左掉头 / 右转+右掉头：参考路标结构，顶部 Material 左转 + 下方 U 形回环与向下箭头
  - `AHEAD_LEFT_LU_TURN` / `AHEAD_RIGHT_RU_TURN` / `LEFT_RU_TURN` 分别按直+左 / 直+右 / 左+右理解，复用对应图标
  - **车道数据归一化**：兼容 AMap `showLaneInfo` 单条回调的整组 `backgroundLane` 与数组回调的每车道推荐标记，按车道拆分渲染；修复 `LEFT_IN_AHEAD` 分支误把直行车道当成“直行+左转”的问题
  - **逐方向高亮**：移除按当前 maneuver 方向折叠车道的 `myDir` 逻辑，改为按方向拆分子路径分别着色——与当前 maneuver 方向一致的部分用主题蓝高亮，复合车道中其它方向置灰（如需要直行时 fork_right 只亮直行杆、右分支灰色）；不再需要该方向的车道保持灰色；特殊车道（公交/潮汐/可变）仍按推荐状态着色
  - **并线按直行处理**：`MERGE_LEFT` / `MERGE_RIGHT`（匝道/高架汇入）不再当作左/右转，车道高亮取直行，避免整条车道条全灰
  - **高亮方向回退**：AMap 车道数据属于当前路口，转向卡 maneuver 可能还在更远处；当所有车道都不含 maneuver 方向但存在直行车道时回退为直行高亮；相关方向解析抽到 `LaneDirections.kt` 并加单测
  - **共享底杆**：分叉/掉头字形中直行与分叉方向共用的底端主杆单独标记（`LanePart.dir = null`），任一方向高亮时一起点亮，修正“左转分支蓝、底杆仍灰”的割裂感
  - **右前方/左前方 45° 分支**：`fork_left/right` 新增 45° 变体（`ForkLeftSlight`/`ForkRightSlight`），maneuver 为 `LEFT_FRONT`/`RIGHT_FRONT` 时自动选用，斜分支与转向卡 45° 图标角度一致；**纯右转/纯左转车道**同步使用 `SlightRightLane`/`SlightLeftLane` 45° 变体

## [0.10.1] - 2026-09-24

### 变更

- **路线步骤改半屏 sheet**：全屏二级页改为**半屏底部 sheet**（上半地图可见、不再整屏遮罩），点步骤仍收回并进预览
- **步骤标记点样式**：路线白点改**白芯+蓝环**并加大到 **24px**，在蓝色路线上更清晰协调

## [0.10.0] - 2026-09-24

### 新增

- **路线步骤二级页**：上拉面板「路线步骤」改为**全屏二级页**（时间轴列表：竖连接线+节点转向箭头+路名+该段距离，含中间直行段），保持主图面积；数据源自选中路线 `AMapNaviPath.getSteps()`
- **步骤预览模式**：二级页点某步骤→列表向下收回、进入预览：顶部步骤卡（转向箭头+路名+距离）、地图跳该路口并**在路线上以白色圆点（≈路线线宽）标记该路口**；底部预览栏上排=左/右靠边切换+中间大字总时间/距离+小字步骤，**退出预览单独居中**于栏底；**预览态隐藏车速环与地图位置箭头**；地图区左右滑动切换步骤。车道仅当前即将路口实时显示（SDK 限制）

## [0.9.0] - 2026-09-23

### 新增

- **TBT 车道引导抽屉**：接入 `AMapNaviListener.showLaneInfo/hideLaneInfo` 聚合为 `NaviSession.lanes`；前方路口有车道信息时**自转向卡下缘向下展开一层抽屉**（同一卡片内），每车道一个箭头（箭头取 `backgroundLane`=该车道真实走向，修复误用 frontLane 导致非推荐车道显示直行），**推荐车道箭头蓝色、非推荐深色**（不填充背景），车道间以车道线分隔（支持虚/实）；hideLaneInfo 收起；地图不画车道线（SDK 仅车道引导数据、无车道级导航）
- **特殊车道字形 + 调试日志**：公交/潮汐/可变车道分别用 Material 字形（`directions_bus`/`swap_vert`/`autorenew`），空车道显示空白（不再回退直行）；`showLaneInfo` 增加真机调试日志（逐车道打印 backgroundLane/frontLane/laneTypeId/推荐，用于确认潮汐/可变当前态编码）
- **组合车道箭头方向选择**：组合车道不画组合箭头，显示单方向箭头=若组合含当前 maneuver 方向则显示该方向，否则显示组合主方向（left>right>uturn>straight）；如需要直行时左+直车道显示直行、左+掉头车道显示左

### 变更

- **RouteBar 对齐 Google Maps 编辑布局**：拖动把手在**行右侧**、删除 × 在**最右**（GM 停靠点编辑式）；编辑态**去除交换按钮**（拖动重排已覆盖其语义），确认动作由右上对勾改为**列表末右对齐「完成」按钮**（与停靠点行同高）；整条编辑列表（起终点/添加/完成）合并为一个白色圆角大气泡卡，明显浮于地图之上
- **起点非当前位置时仅预览**：起点被拖成 POI 后引擎无法从该点导航，RoutePanel 隐藏「开始导航」按钮仅作预览；起点为「我的位置」时恢复「开始导航」
- **全部停靠点可删除（含起点「我的位置」)**：删除后下一停靠点成为新起点，剩 <2 停靠点退出路线态；列表不含当前位置时，添加途经点内联搜索提供**「我的位置」选项**可加回为停靠点；拖动把手与删除 × 跨行垂直对齐

## [0.8.0] - 2026-09-23

### 新增

- **统一停靠点列表（Google Maps 式全拖重排）**：路线重构为 `List<RouteStop>`（`MyLocation | Poi`），首=起点、尾=终点、中间=途经点；**全部行（含起点/终点）长按拖动重排**，替换原 `selectedPoi + waypoints + swapped` 三态。「我的位置」可拖到任意位置（拖到末位=导航回当前位置，即原 swap 语义）但不可删除；交换按钮=反转整条列表；删除仅剩 <2 停靠点时退出路线态
- **拖动把手图标**：每行右侧官方 Material `drag_handle`（两横杠 =，内联 GmIcons 避免 icons-extended 膨胀）作重排视觉提示；编辑态 POI 行额外显示 × 删除

### 变更

- **RouteBar 紧凑列表化（贴近 Google Maps 编辑）**：去掉逐行气泡，改白卡内**扁平行 + 行间横向分隔线**（无圆角、无灰隙）；行高 52→36dp，占用空间显著降低，呈 GM 编辑式列表
- **修复拖动换位阈值**：`spacingPx` 原硬编码 8dp 与实际行隙不符，改为随行隙/分隔线宽（1dp），保证越过中点换位的判定准确

## [0.7.0] - 2026-09-22

### 新增

- **全局转场动效**（Material 3 Motion，统一走 GmMotion 令牌）：
  - 搜索页与设置页改为**覆盖层滑入/滑出**（地图保留在下层持续组合，Google Maps 式）；转场来源与入口位置一致：搜索自顶部滑入（入口为顶部搜索栏，同 Google Maps 搜索面板下展）、设置自底部滑入（入口在底部抽屉）
  - 浏览态 ↔ 路线态 chrome 交叉过渡：层间交叉淡化 + **元素级方向入场**（RouteBar/搜索栏自顶部滑入、RoutePanel/抽屉/巡航卡片自底部滑入，转场来源与元素方位一致）；退场以旧选点快照渲染不闪空
  - 巡航卡片 / 收藏抽屉互斥切换改为双向滑入滑出；抽屉展开/收起加弹簧高度动画（animateContentSize）；RouteBar 途经点行增删/内联搜索展开同样弹簧过渡
  - TBT / 巡航屏入场：转向卡（搜索栏）自顶部滑下、信息栏（统计栏）/车速环自底部滑上——共享 MapView 地图连续不闪，过渡感由 chrome 动画承担
  - 回中按钮淡入淡出 + 弹簧缩放；FAB 底距随底部组件切换平滑过渡
- **相机动画**（`animateCameraTo` 助手）：选点飞行 400ms、进入导航/巡航视角飞行 600ms、回中 300ms、**导航/巡航退出回浏览视角 400ms**（原瞬移弹回）；逐帧跟随保持 moveCamera 实时性不受影响
- **到达终点自动退出**：引擎到达回调后展示 2 秒到达态（转向卡「到达终点」）自动退出导航，并清空整个路线会话回到干净浏览态（行程已完成）；与手动中途退出区分——后者保留选点与途经点便于继续原路线
- **退出导航后途经点保留**：途经点状态从 MapScreen 提升至 MainActivity（与 selectedPoi 同级），导航往返不再丢失（此前退出导航后终点保留而途经点丢失，不一致）；换新目的地/清除选点时自动清空
- **TBT 导航中显示终点/途经点标记**：此前切屏进入导航时共享 MapView 重置会清掉地图页标记，TBT 只有路线线；现终点红 Pin 与途经点序号圆点在导航中持续可见（与路线编辑页同款样式，descriptor 移入 NavigationIcons 共享）；途经点观察 `NaviSession.waypoints`，面板中途增删实时上图
- **途经点长按拖动排序**：编辑模式下长按途经点行拖动，越过相邻行中点实时换位（拖动行上浮加阴影），序号自动重排、路线自动重算

### 变更

- **RouteBar 途经点配置收进编辑模式**：默认仅显示起终点行与途经点只读行（不再直接展示「添加途经点」）；点铅笔进入编辑模式（图标变对勾、 tint 高亮）才展开添加行与行尾 × 删除，完成/退出编辑自动收起内联搜索
- **途经点序号数字居中**：圆点内数字去 Compose 字体 padding（`includeFontPadding=false` + 行高收紧），实测偏差从视觉偏移降到 ±0.5px

### 修复

- **夜间模式硬编码色全面清理**（路线卡反馈触发的全量审计）：
  - 路线卡选中态硬编码 `GmColors.Blue50` 浅蓝底，夜间与浅色 onSurface 文字冲突不可读；改主题令牌并按「填充不跳变、勾边为主」调优——选中底 `primaryContainer`（浅色=Blue50 微淡蓝，夜间=#2A3240 微蓝调暗面，与未选中 DarkElevated 仅微弱差异），勾边 `primary` 加粗至 2dp（浅色=Blue600，夜间=Blue300）作为主选中提示
  - 车速环固定白底夜间眩光：底改 `surface`、数字/单位改 `onSurface`/`onSurfaceVariant`、圆环改 `primary`（超速红保持安全语义色）
  - TBT/地图页 `ACCENT` 常量与巡航统计文字改 `colorScheme.primary`（浅色=Google Blue 原样，夜间=Blue300 保证暗底对比度）
  - 搜索栏图标/占位文字、FAB 默认图标色的 Gray700 改 `onSurfaceVariant`（夜间自动变浅）
  - 「开始导航」按钮硬编码 Blue600/白改默认 `primary`/`onPrimary`（夜间=Blue300 底+深字）；面板抓手与抽屉抓手 Gray300 改 `outline`；规划 spinner 改 `primary`
- **巡航入场飞行动画被预设抵消**：CruiseScreen 的瞬时相机预设（防首启跳北京的旧逻辑）会把入场 600ms 飞行覆盖成瞬切；预设改条件化——相机与目标远距（>~50km，首启引擎默认北京）才瞬移，近距（浏览卡片进巡航）保留当前相机交给飞行动画；MapScreen 返回浏览的种子相机同规则（远瞬移/近动画）
- **返回键层级**：覆盖层（搜索/设置）优先于导航/巡航处理——修复巡航中打开搜索后按返回会误退巡航（应先关搜索回到巡航）

## [0.6.0] - 2026-09-21

### 新增

- **浏览态底部收藏抽屉**（Google Maps 式，替代顶部收藏卡与设置 FAB）：收起态为「家 / 公司 / 收藏 N」快捷 chips（一点即导航，未设不占位）；展开态（抓手点击或上滑）分两区——**常用地点**（家/公司专用行：未设点击进选点模式，已设点击导航、⋮ 菜单更换/取消设为）与**我的收藏**（普通收藏，⋮ 删除——收藏删除首次可用），底部「路线喜好」入口收编原设置页；与巡航卡片、路线面板按状态互斥，展开时隐藏回中按钮
- **家/公司选点模式**：抽屉点「设置家/设置公司/更换」进搜索页，顶部横幅提示「正在设置家：搜索并选择位置」，选定即存为对应类别并返回地图（不发起导航）；家/公司全库唯一、后设覆盖先设；低频设置与高频收藏彻底分离
- **途经点地图序号标记**：蓝底白字序号圆点（与 RouteBar 途经点行序号对应），增删途经点同步增删标记，路线全览视野纳入途经点

### 修复

- **清空选点后路线/图钉残留**：规划效果在选点清空时提前返回，上一轮的路线与标记未清理；现每轮先清全部覆盖物再重绘
- **路线编辑页按返回直接退出到桌面**：BackHandler 未覆盖选点状态（selectedPoi），系统返回落到 Activity 默认行为；现返回先清除选点回到浏览地图（搜索页叠在路线态上时仍先退回路线页，层级顺序：导航 → 巡航 → 搜索 → 设置 → 路线编辑）
- **TBT 回中按钮位置错误**：拖动地图后按钮出现在屏幕右侧垂直居中处、未贴底悬浮；改为右下角悬浮于信息栏上方（与左下车速环同高）
- **途经点联想结果全国乱序**：内联搜索未传当前定位，曾选到 1300 公里外结果；现附近优先

### 变更

- **搜索结果心形升级**：已收藏地点显示实心心形（未收藏为空心），点击切换收藏/取消（普通收藏）；家/公司地点显示实心但心形不处理（归抽屉常用地点区管理），杜绝误降级
- 路线编辑（选点）状态隐藏回中按钮——回中会破坏起终点全览视野，且该状态下无跟随相机可恢复
- 地图页顶部仅保留搜索栏（收藏卡下移入抽屉、设置 FAB 移除），视野更干净

## [0.5.2] - 2026-09-20

### 变更

- **转向图标映射补全**：核对高德 IconType 全部 57 类，补齐 8 个驾车相关缺口——左右汇入（官方 merge）、环岛直行/掉头/左转环道变体（roundabout/u_turn）、服务区（官方 local_gas_station）、收费站（place）；其余为步行/轮渡/地铁等非驾车类型（永不触发）与语义中性项，回退直行

## [0.5.1] - 2026-09-20

### 新增

- **巡航卡片（对齐高德手机版进入方式）**：驾驶检测（车速 ≥20 km/h 持续 15 秒）不再自动切换全屏巡航，改为浏览页底部弹出巡航卡片（与 TBT 同构：车速独立为左下车速环，底栏全宽贴底、顶部圆角+抓手、左侧收起/右侧进入、道路名+限速/电子眼），点击卡片进入全屏巡航（巡航会话无缝移交，统计连续累计），× 收起；停车 60 秒自动收起卡片并停止后台巡航会话；选点规划路线时自动让位。设置项更名「驾驶时显示巡航卡片」

### 修复

- **定位按钮悬浮感不足**：浮动控件阴影 3dp 低于 M3 规范，`GmFab`/`GmSearchBar` 提升至 6dp（定位/设置/回中按钮与搜索栏在地图上明显浮起）
- **驾驶中手动退出巡航会被反复拉回**：退出后自动巡航计数器立即重启，15 秒后再次触发；现加再触发保护（`AutoCruiseGuard`）——手动退出（× 按钮/返回键）后需车速降到 20 km/h 以下一次（停过车）才重新武装自动巡航
- **启动图标 Pin 头尾断层**（表现为 Pin 头悬空成"白块"）：`evenOdd` 填充把头圆与尾三角的重叠区也镂空了；改用 nonZero 环绕规则（头圆/尾三角同向并集填充、中心圆孔反向镂空），头尾无缝合并成完整水滴形

### 变更

- **图标语义整改**：交换起终点改用上下双箭头（原圆形刷新易误解为"重新规划"）、TBT 切换路线改用分叉路线图标（Google Maps 同款 alt_route）、家/公司收藏分别用房型/公文包图标（原统一心形或定位针）、搜索历史行改时钟图标（原与搜索结果行同为定位针无法区分）；`GmIcons` 新增 SwapVert/AltRoute/Work/History，路径数据取自官方 material-design-icons 仓库（脚本转换，不引入 icons-extended）
- **TBT 转向图标官方化**：手绘 Canvas 转向箭头（仅左转/右转/掉头/直行四种）替换为官方 Material 机动点图标全集（turn_left/right、slight/sharp、u_turn、roundabout、straight 等 11 种，按 AMap IconType 完整映射，Google Maps 导航同款）
- 地图搜索结果图钉改官方 place 水滴形（红底白孔+白描边）；回中 FAB 改官方 my_location；导航/巡航箭头标记改官方 navigation 纸飞机路径（原手绘比例）

## [0.5.0] - 2026-09-18

### 新增

- **路线编辑内联途经点**：起终点之间新增「添加途经点」行，展开即搜即加（联想附近优先），可连续添加多个、按序号展示并可单条删除；途经点参与算路与导航中的策略重算，交换起终点时顺序自动反转
- **导航中切换路线生效**：开启引擎多路径导航模式（`setMultipleRouteNaviMode`），TBT 面板切换备选路线后转向卡与剩余时间随引擎刷新（此前仅画线切换、引擎仍走原路线）

### 变更

- 交换起终点后地图标记跟随交换：红 Pin 移至实际终点（交换后为「我的位置」并随定位移动），POI 起点画蓝点
- TBT 面板路线卡：当前选中路线排首位
- TBT 展开面板贴底全宽（底部圆角改直角，不再透出遮罩）
- 算路失败自动重试一次（交换/加途经点与上一次算路并发时引擎会报错）

## [0.4.0] - 2026-09-17

### 新增

- **Google Maps 风格设计系统**：Material 3 配色（Google Blue `#1A73E8`、Google Gray 文字阶、语义绿/红/黄）、排版（Type scale）与形状（Shape scale）令牌，明暗双主题
- 可复用组件：`GmFab`/`GmSearchBar`/`SheetHandle`/`GmChip`，自定义 `GmIcons`（MyLocation/Navigation/Layers，内联矢量避免引入 icons-extended）
- TBT 展开面板、路线面板改用 Material 3 交互；动效统一为 emphasized 缓动 + 弹簧
- **行驶中自动进入巡航**：浏览模式下车速 ≥20 km/h 持续 15 秒自动转入巡航（设置可关闭）
- 搜索页顶部显示收藏与常用地点（家/公司），路线栏支持点击编辑起终点

### 变更

- 路线面板改为**非模态锚定面板**（地图保持可见可操作，不再被遮罩变暗），顶部 28dp 圆角 + 抓手 + 关闭按钮
- TBT 底部 ETA 卡：大字剩余时间 + 「HH:mm 到达 · 距离 · 红绿灯」
- 路线卡时长文字恒为深色，选中态由浅蓝底 + 蓝边框表达
- 构建链升级：compileSdk 35、AGP 8.7.3（targetSdk 保持 34，因高德 SDK 原生库未满足 Android 15 的 16KB 页对齐）
- CI release 流水线同时产出并归档 **AAB**（供 Play 上架）与 APK

### 修复

- **TBT 面板内路线卡无法切换**：ModalBottomSheet 手势与 pager 滑动冲突，路线卡改 `userScrollEnabled=false` + `scrollToPage` 程序化切换
- 巡航箭头启动加固：进入巡航的引擎调用失败不再导致箭头缺失（runCatching 保护）

## [0.3.1] - 2026-09-16

### 修复

- **高德分享短链不识别**：`surl.amap.com` 短链自动网络展开解析（后台线程），`uri.amap.com` 直链按"经度在前"的 position 参数解析并处理坐标系（wgs84/baidu 自动转 GCJ-02）
- **导航中连续切换路线错乱**：路线切换（停止→选中→重启引擎）加防重入保护，引擎重启窗口内的重复请求被忽略

## [0.3.0] - 2026-09-16

### 新增

- **Android Auto 接入即自动巡航**：车机连接后自动进入巡航（宿主地图居中跟随、车速/限速实时显示），断开车机自动回收
- **车机端搜索导航**：巡航屏搜索入口 → 车机输入/语音搜索 → 点选结果直接发起导航，巡航自动切换为导航态
- 导航态车机屏地图平移（PAN 按钮，退出自动回中）
- 项目文档：README（功能/截图/构建指南）、GPL-3.0 许可证

### 修复

- **TBT 路线切换不生效**（真机）：选中路线后画线与引擎状态均不更新——路线数据改为跟随选中路线的 StateFlow，TBT 画线随切换重绘，`selectRouteId` 返回值纳入校验
- **AA 启动器不显示应用**：缺失的 `minCarApiLevel` 声明导致宿主绑定即崩，应用被启动器剔除

## [0.2.0] - 2026-09-15

### 新增

- **导航语音播报**：接入系统 TTS 播报引擎导航文本；支持分类开关（电子眼/违章拍照、限速提醒）
- **巡航中设置目的地**：巡航页顶部新增搜索栏，选定地点后直接转入导航
- **定位视觉全面升级（地图模式）**：自绘定位三件套——淡化精度圈 + 粗略方向扇形（覆盖在精度圈上，同半径）+ 圆点；方向来源支持旋转矢量传感器（静止时也有航向，GPS 航向优先）
- **统一重回中心按钮**：地图/巡航/导航三屏统一；巡航与导航中拖动地图后出现，点击恢复跟随
- **路况图层**：三屏开启实时路况显示
- **导航偏好持久化**：默认路线策略改为下拉菜单选择（躲避拥堵/不走高速/高速优先等），写入设置并实际参与算路

### 变更

- 路线卡片吸附改为左侧对齐（地图页与 TBT 面板），选中路线置顶显示
- 昼夜模式设置合并为单行循环切换（自动 → 白天 → 夜间）
- TBT 底部栏手势区扩大（整栏上拉展开、头部下滑收起）
- TBT 位置箭头位置校准至屏幕约 60% 高度，不再被底部信息栏遮挡

### 修复

- **国内定位系统性偏移**：系统 GPS（WGS84）此前未转 GCJ-02 直接上底图，国内会出现数百米偏移（华南约向北 300m）；地图/巡航/引擎注入统一转换
- **切屏闪跳北京**：相机预设改用 lastKnown 位置，不再先跳引擎默认北京再等首定位跳回
- **巡航速度偶发异常**：速度/里程统计不再消费 lastKnown 种子回放（旧位置与首个实时 fix 的位移差会被误算成瞬时速度）
- **切屏后地图长时间灰屏**：引擎销毁后重建需 40~90 秒，导致地图页无定位圆点、TBT 无箭头/路线；改为全局共享单例 MapView，切屏即恢复
- **巡航速度虚高 3.6 倍**：`NaviInfo.currentSpeed` 本已是 km/h 却被再乘 3.6（36km/h 显示 ~130）；速度改由引擎 NaviInfo 独家提供
- **巡航方向角跳变**：系统 GPS 注入位置携带 GPS 航向；位移推算航向要求移动 ≥8m，单点噪声不再引起箭头方向跳变
- 夜间模式下搜索结果标题为黑色不可读的问题

## [0.1.0] - 2026-09-15

### 首个发布

- 高德地图集成：地图显示、定位（系统 GPS 直读）、搜索（联想 + 历史 + 结果）
- 驾车导航：多路线规划与切换、自研 TBT 界面（转向卡/车速环/上拉面板）
- 巡航模式：3D 视角、行程统计、电子眼提醒
- Android Auto 适配（Navigation Template，Side Load）
- 收藏与常用地点（家/公司一键导航）、沿途搜索
- 接收第三方应用分享的位置（含百度坐标自动转换）
- 设置页：导航偏好、语音播报、昼夜模式
- 高德隐私合规弹窗（首次启动）
