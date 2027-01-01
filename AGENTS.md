# AI 开发指南

## 项目上下文

应用名称：**Amapilot**（包名 `com.amapilot`）——基于高德地图 SDK 的 Android 导航应用：地图/搜索/定位、自研 TBT 导航、巡航模式、Android Auto 自绘车机屏、分享位置接收、收藏与地点历史、沿途搜索、设置页、高德隐私合规首启弹窗。

## 技术栈

- Kotlin · MVVM + Jetpack Compose（Material 3）
- minSdk 26 / compile & targetSdk 36
- 高德 Navi/3DMap 11.3.300 + Search 9.8.1 + Location 11.3.300（官网一体包，`scripts/fetch-amap-sdk.sh` 拉取并 md5 pin；SDK 二进制不入库）
- androidx.car.app 1.7.0（AA Host API 8）

## 项目结构

```
app/src/main/java/com/amapilot/
├── AmapilotApp.kt          # Application：进程级 key 注入（覆盖全部入口）
├── map/
│   ├── MapScreen.kt        # 地图主页：搜索栏/路线卡/多路线/定位FAB/巡航卡片/收藏抽屉
│   │                        #   + 地点卡（底图 POI 点击/长按选点 → 周边分类/关键词搜周边/〔路线〕探索链）
│   ├── MapHolder.kt        # 全局共享单例 MapView（三屏复用；离屏绝不 onDestroy）
│   ├── MapMode.kt          # 浏览/巡航/导航模式（定位图标样式）
│   ├── HeadingSensor.kt    # 旋转矢量传感器航向
│   ├── PoiSearcher.kt      # 搜索封装（Inputtips/PoiSearch/regeoPoint；NEARBY_CATEGORIES 周边分类）
│   ├── SearchScreen.kt     # 搜索页（联想/历史/结果）
│   ├── SearchViewModel.kt  # 搜索页 ViewModel（防抖联想）
│   ├── LocationSources.kt  # 系统 GPS 定位源（绕 AMap 定位鉴权）
│   ├── LocationManager.kt  # （stub）
│   └── IndoorMap.kt        # 室内图 helper（激活监听/楼层表/切层副本语义）
├── navigation/
│   ├── sdk/                # AMapNaviView 手机导航渲染器（SDK 地图/路线/车标/相机）
│   ├── NaviSession.kt      # 导航数据层（StateFlow，手机+车机共用；路线/路况/车道/已走边界）
│   ├── NaviText.kt         # 方向卡共用文案 + 距离梯级 + 停止线口径（基础提前量 + 按路口几何自动调整，显示/播报单一来源）
│   ├── PhoneDrivingScreen.kt # 手机导航/巡航入口；导航地图交给 navigation/sdk，叠加层保留 Compose
│   ├── RoutePlanner.kt     # 多路线驾车规划
│   ├── RouteSmoothing.kt   # 路线转角圆滑（二次贝塞尔，全部转角统一小弧 CUT_METERS；绘制消费层换算）
│   ├── StandstillGate.kt   # 停车态判定（车表轮速优先、EMA+锚点逃逸兜底；速度归零+冻结死区）
│   ├── UserCamera.kt       # 用户相机闲置窗口 USER_CAM_IDLE_MS（拖动/缩放后 30s 自动恢复跟随，手机/车机同源）
│   ├── AutoZoom.kt         # 速度自适应缩放曲线+高速下探+机动时间窗口+车锚点渐变（手机/车机单一来源）
│   ├── GuidanceController.kt # 机动/语音播报调度（区内转向节流）
│   ├── InternalRoadMute.kt   # 内部道路播报降噪（重算首播后静音/转向节流/出区强制播报）
│   ├── VoiceSpeaker.kt     # 系统 TTS 播报
│   ├── NavigationLauncher.kt # AmapNaviPage 入口（备用）
│   ├── CruiseSession.kt    # 巡航数据层（GPS 统计+引擎电子眼；幂等 start）
│   ├── CruiseScreen.kt     # 巡航屏（3D 视角/电子眼卡/车速环）
│   ├── CruiseMode.kt       # 自动进入巡航判定
│   ├── LaneDirections.kt   # 车道方向/高亮解析
│   ├── ManeuverTypes.kt    # AMap IconType/车道 → AA Maneuver/Lane 映射（updateTrip 用）
│   ├── ManeuverIcons.kt    # 机动/车道图标
│   └── NavigationIcons.kt
├── data/
│   ├── FavoriteRepository.kt / FavoriteValidator.kt  # 收藏（家/公司/普通，JSON 持久化）
│   ├── HistoryStore.kt     # 搜索历史
│   └── PlaceHistoryStore.kt # 地点历史（车机首页/手机历史区同源）
├── settings/
│   ├── SettingsScreen.kt   # 导航偏好/语音播报/昼夜模式/配置备份（Prefs 持久化）
│   ├── KeySetupScreen.kt   # 首启 key 引导页
│   ├── AmapKey.kt          # 内置/覆盖 key 判据
│   ├── AmapPrivacy.kt      # 高德隐私合规断言（maps/search/location 三模块）
│   └── ConfigBackup.kt     # 配置加密导出/导入（.amapilot）
├── auto/                   # Android Auto（自绘地图 + NavigationTemplate，见 docs/CAR_UI_DESIGN.md）
│   ├── NavigationCarAppService.kt / NavigationSession.kt  # CarAppService 入口/会话
│   ├── NavigationScreen.kt # 三态统一裸 NavigationTemplate + 250ms ticker + Surface 重试
│   ├── CarMapDisplay.kt    # 核心：CarMapControl 单例 + 持久 VD + CarMapPresentation
│   ├── CarMapUi.kt         # Compose 叠加层（转向卡/路程卡/按钮行/车道/右轨）
│   ├── CarUiGeometry.kt    # 全部几何常量（绘制与命中测试单一来源）
│   ├── RouteFollowGeom.kt  # 沿路线折线外推几何
│   ├── OverviewGeometry.kt # 全览取景点集 = 剩余路线（车位弧长 → 终点；纯函数）
│   ├── PassedRouteRatchet.kt # 已走边界棘轮
│   ├── CarRouteStarter.kt  # 车机端发起导航（先算路再 start）
│   ├── CarRouteSelectScreen.kt # 选路 pushed 屏
│   ├── CarSettingsScreen.kt # 设置半屏
│   ├── CarSearchScreen.kt  # 宿主 SearchTemplate 搜索屏
│   ├── CarSearchRelay.kt   # 手机输入 → 车机搜索中继
│   ├── CarSensorRelay.kt   # AA 车机 GPS/车速中继（CarHardwareManager；双层退化回落手机 GPS）
│   ├── TripPusher.kt       # 仪表盘/HUD 行程推送（updateTrip：Trip 构建 + 内容变化节流，进程级单例）
│   ├── ClusterNavigationSession.kt # 仪表板屏会话/屏（Cluster Display API：裸 NavigationTemplate）
│   ├── ClusterMapDisplay.kt # 仪表板屏自绘管线（第二 VD + 第二 MapView：地图/路线/车箭头）
│   └── HostDispatchHealer.kt # 宿主双 bind 自愈
├── share/
│   ├── ShareReceiveActivity.kt / AmapShareResolver.kt / CoordConverter.kt
└── ui/
    ├── MainActivity.kt     # 隐私→权限→key→地图/搜索/TBT 页面切换
    ├── components/         # LaneRow、LaneBarBitmap（lanesImage 位图）、SpeedRing（手机+车机共用）、IndoorFloorPicker（室内楼层竖排）、PrivacyPolicyDialog、GmComponents
    └── theme/              # Material3 主题（GmIcons/Motion/Shape/Type/Color）
```


- **导航渲染架构（SDK view 定稿）**：手机与 Android Auto 导航态地图统一由 `AMapNaviView` 渲染，负责底图、导航路线、已走段、车标、机动箭头和引擎导航相机。路线规划/会话/播报/路线选择仍由 `RoutePlanner`、`NaviSession` 与 `GuidanceController` 持有；转向卡、车道、车速、设置及宿主模板由 Compose/car-app 负责。巡航和浏览态继续使用 `MapView`。原自绘 TBT 地图渲染器、车机 Presentation 与 SDK 验证页快照放在仓库根 `archive/navigation-self-drawn/`，不属于 Gradle source set。
- **手机导航进场三连跳的根因与修复（2026-12-30 实测实录，勿回退）**：开始导航后「跳动几下」= 三个独立跳变源叠加——
  ①`AMapNaviView` 构造在**主线程同步初始化 native 引擎**（模拟器 swiftshader 2~3s、真机约 1s），DisposableEffect 里同步创建会挡住 Compose 首帧，用户先看冻结的路线预览；②新 GL 表面冷启 = 黑屏帧；③引擎无定位前相机冻在**默认位**（不是车位），首定位锁车再全幅跳转 + zoom 从默认位档位跳到锁相 zoom。修复（`PhoneSdkNavigationScreen` + `PhoneSdkNaviView`）：
  **a)** 引擎创建改为 `main.post` 延后一轮消息——Compose 重组/effect 在帧回调内执行，post 的消息必然排在本帧 draw 之后，纯色遮罩先绘制、引擎初始化冻结的是遮罩（视觉无感）。**勿用 Choreographer `postFrameCallback` 门控**：UI 空闲后无新帧、回调永不触发 = 引擎不创建、导航卡死在遮罩（模拟器实录）；**b)** warm-up 遮罩（底色 = window_background_day/night，chrome 在其上照常就位）+ onMapReady 淡出 + 8s 兜底（对齐 MapScreen 冷启占位档）；**c)** 相机种子：构造时与 onMapLoaded 后各 `moveCamera` 一次到当前车位（引擎定位 ?: 系统 GPS lastKnown GCJ），**种子 zoom 必须与 setLockZoom 一致**否则锁车时缩放跳变；**d)** 手机锁相 zoom 接 `ManeuverZoom`（与车机同源；此前 SDK 默认 lockZoom=18 恒定，45km/h 过近约 2 档）。诊断：logcat `-s PhoneNavScreen PhoneSdkNaviView`（effect enter/initEngine/creating/seeded/map loaded 全链时序）。


## 高德 SDK 集成陷阱（结论速查）

- **可嵌入导航 View = `AMapNaviView`（2026-12 实验实证，推翻旧结论「不存在」）**：
  `com.amap.api.navi.AMapNaviView`（FrameLayout）在一体包 11.3.300 里完整可用——
  SDK 自家 `AmapRouteActivity` 用的就是它；可放进自建 Activity（`AMapNaviView(ctx,
  options)` + `onCreate(bundle, activity, AmapPageType.NAVI)` + onResume/onPause/
  onDestroy + `AMapNavi.getInstance().calculateDriveRoute/startNavi` 驱动，地图/
  路线/箭头/跟随相机/自动 zoom 全由 SDK 管）。debug 实验页：
  `src/debug/.../SdkNaviTestActivity.kt`（`am start -n com.amapilot/.navigation
  .SdkNaviTestActivity --ei mode 1`；mode 0=SDK 默认基线、2/3=路口放大图移位对比）。
  削减与定制 API 实测结论（全部模拟器 EMULATOR 验证）：
  ① `setLayoutVisible(false)` 一键藏全部内置 UI（顶卡/底栏/缩放钮/全览钮/路况条），
  只剩路线+车标+大转向箭头；② 车箭头 = `setCarBitmap(自绘位图)`（替换白盘/光晕/蓝三角）；
  ③ **罗盘方位环是两层渲染，须两个开关都关**：圈层 = `setCarOverlayVisible(false)`
  （「车 overlay」装饰层；车标本体走定位图层不受影响），字标层（东南西北 + 红北徽）
  = `setFourCornersBitmap(透明位图)`（fourCorners 即四个方位角位图）。`setCompassEnabled
  (false)`/`DirectionView` 替换均无效——DirectionView 在削减态下从不创建；④ 路线白色鱼骨 = 路线上的
  arrowOnTrafficRoute **纹理**（`RouteOverlayOptions.setArrowOnTrafficRoute(透明位图)`，
  `setArrowColor(TRANSPARENT)` 无效）；已走段鱼骨 = `setPassRoute/setPassFairRoute
  (纯灰块)` 保线去箭头；⑤ 车↔终点白色直线 = `setLeaderLineEnabled(0)`；⑥ 电子眼
  显示 = `setMonitorCameraBitmap(透明位图)` + `setShowCameraDistance(false)`（实测
  `setOnRouteCameShow`/`setCameraBubbleShow` 都压不住路线旁的红环气泡——那层的
  正主是 monitorCamera 标记位图），pref 关=换透明位图、开=默认 → 与自家「电子眼
  播报」开关同源联动；⑦ 相机三态 = `setNaviMode(CAR_UP/NORTH_UP)` + `displayOverview()` +
  `recoverLockMode()`（vision 实测三态全部生效）；**⑧ 操作绑定层（BottomBar 移植
  实测）**：自绘 TBT 的交互全在 Compose 层、地图上方，换 SDK 底图不受影响——上拉
  面板（垂直手势+把手+ModalBottomSheet，展开时地图继续跑）、取消导航（finish）、
  换路（以**当前位置**为起点轮换策略 `calculateDriveRoute` 重算，引导不中断，与手机
  TBT recalculate 同语义）、路线步骤列表（`navi.naviPath.steps` 实时数据；step 无
  路名字段只有 length/time）、车速环（onLocationChange speed×3.6）；沿途搜索/
  途经点/设置面板/步骤预览/语音播报（GuidanceController 接 NaviInfo）= 真迁移
  待接项；⑨ 车道数据 = `showLaneInfo/
  hideLaneInfo` 引擎回调，**与 SDK 车道条渲染无关**——削减态照常推送，可喂自绘
  LaneRow（归一化逻辑同 NaviSession：数组版每车道 backgroundLane 优先、单条版整组
  拆分）；⑩ 路口放大图 = **三种 cross 开关全关才彻底不显示**（`setRealCrossDisplayShow
  (false)` + `setModeCrossDisplayShow(false)` + `setEyrieCrossDisplay(false)`，只关前
  两个时面板仍会在默认位置冒出——eyrie 是第三种）——**产品定稿：全关，路口引导只留
  自绘方向卡**（放大图与方向卡职责重叠且覆盖地图中央）；`setCrossLocation(landscape,
  vertical)` **只控位置不控尺寸**（SDK 默认近正方形 ~1020×1040；窄 rect 不缩放，若
  未来要恢复放大图此 API 挪位置）；⑪ 自定义 Activity 子类 =
  `AmapNaviPage.showRouteActivity(ctx, params, callback, Class<AmapRouteActivity>)`
  重载（未实验）。**⑫ 室内图在 AMapNaviView 上不可用（2026-12 实验定论）**：
  导航到「地下停车场」POI（搜索拿真实坐标）→ 引擎把终点**吸附到最近街道**（apm 地库
  POI 坐标 → 车停在楼边北湾子胡同，车库内部道路不作算路终点锚）；zoom 20 + 相机
  压楼体 footprint + 定位层持续 FOLLOW 武装（MapView 的武装手法）——室内激活回调
  **零触发**；结构证据：AMapNaviView 全类无 indoor API、navi 包字节码不引用
  IndoorBuilding/showIndoorMap（室内模块只在 maps 包），其实内部定位层由 navi
  控制器接管（custom.a 自持 AMapLocationListener），外部 myLocationStyle 武装会被
  顶回。高德 App 的地库模式不走这条嵌入链路；地库显示的可行路径 = 混合方案（检测
  停车场 link/位置流断供 → 切自研 MapView（MapHolder 室内全链路已验）渲染平面图 →
  出库切回 navi view）。**坐标探针技巧**：拿 POI 真实坐标 = 浏览态 app 搜 POI →
  点结果 → 设为目的地 → logcat `-s AmapilotPoi` 的 `planRoute to=(lat,lng)`。
  另：EMULATOR 模式 onLocationChange 的 speed 字段**直接携带 setEmulatorNaviSpeed
  的 km/h 值**（stepRemain 递减实测车按配置速度移动；曾误判「引擎当 m/s 报」——
  162 km/h 是实验代码 ×3.6 的显示侧错误，已修正勿回退）；真机 GPS 才是 m/s。**⑬ SDK 底图上车机 VD/DHU
  （2026-12-29 四分辨率实证，补丁 `app/src/debug/patches/sdknavi-car-dhu-experiment.patch`
  + `amapilot_car_sdknavi` 门控 8 档）**：①渲染可行——底图/3D 楼/路线蓝线（实线+路况
  彩色段）/已走灰线/大转向箭头/红绿灯 marker 全渲染；800x480/1920x1080/720x1280/
  1080x1920 四分辨率满铺、无 GL 裁切、车锚点 65~73% 高度比例保持。②**setCarOverlayVisible
  (false) 在车机 VD 上把车标整层杀掉（默认白盘/自绘位图同死）——推翻手机端结论
  「车标本体不受影响」**（gate 5/6 二分链定案）；产品配方 = 车机路径**不调它** +
  `setCarBitmap` 自绘纸飞机 + fourCorners 透明位图（gate=8 实证：纸飞机干净无白盘
  无光晕）。③SDK 默认 `lockZoom=18` 且 `autoZoom=false`（导航相机锁死 18 不随速度，
  45km/h 过近约 2 档）→ `setLockZoom(16)` 实证生效。④`setCustomScreenDensity` 对
  navi 视图字号效果弱（1.2/1.5/1.8 三档 ≈16→20px 弱梯度，非 MapView 同款线性）。
  ⑤右缘路况进度条（TrafficProgressBar）裁剪不稳 → 正主 = **`options
  .setTrafficBarEnabled(false)`**（终版帧实证移除）；**勿用 `view.setTrafficLine(false)`**
  ——它关的是底图道路路况色带（误诊实证，底图路况应保留）。⑥**SDK 车道条（机动处
  车道气泡/DriveWayView）= `options.setLaneInfoShow(false)`**（实证：气泡移除且
  showLaneInfo/hideLaneInfo 数据回调**不受影响**照常喂自绘 LaneRow——车道显示只留
  方向卡内自绘行的产品要求达成）；自绘车道行随 rec 语义正确渲染（双蓝高亮+分隔线）。
  待裁残留件：红绿灯三 dot pill（`view.setTrafficLightsVisible(false)`/
  `setShowTrafficLightView(false)` 已定位未验证）、拥堵红气泡（随拥堵段自现自隐）。
  ⑦卡片栈全链预览通过：SDK 监听器合成 NaviState →
  CarMapOverlay 三卡（方向/路程/车速环）+车道流实时刷新，停止线口径/ETA/距离
  梯级全部自洽（与 NaviSession 真数据同源同径）。⑧**SDK 视图无 AA 分屏可见区感知**
  （媒体副屏盖右半时车位锚点在被盖区、地图不避让）——真迁移的产品级 gap，需查
  view padding/锚点方案。⑨EMULATOR 引擎位置流慢热：startNavi 后首位置可延迟
  ~1min（期间相机冻在引擎默认位、onNaviInfoUpdate 零回调）——判读需等 loc 流。
  ⑩弱模拟器容量边界：1333x666 GL 缓冲（1/0.6 布局补偿）即触发 AA 宿主 FATAL；
  HD+320dpi（Compose 2× dp）触发 app ANR；长会话后模拟器 wedge（SystemUI ANR
  循环/goldfish-ril segv/adb emu kill 被 guest 无视——须 WSL 侧 kill qemu 进程；
  pgrep 自匹配坑用 `qemu-system-x86[_]64` 括号写法）。⑪DHU 无关但同轮踩坑：
  -no-window 模拟器 `adb screencap` 恒黑（虚拟显示无 GL 消费端）→ 手机侧视觉
  判读只能 uiautomator dump 文本，且 dump 失败会**返回陈旧文件**（先 rm 再 dump）。
  ⑫**实验架构红线（2026-12-29 用户定稿，勿再犯）**：debug 实验不允许另起平行导航
  管线（presentation 直调 calculateDriveRoute/startNavi + 接管 CarMapControl 回调）
  绕开 CarRouteStarter/NaviSession——模板层全失明（顶栏形态/宿主行程卡/navManager
  sync 全要打旁路补丁），且 dismiss 无条件还原注入会清空 release 注册的回调
  （路程卡按钮死亡实例）。正确接线（本轮实证通过）：宿主行程卡喂实验快照
  （NavigationScreen.tripCardState 单源：presentation.sdkNaviSnapshot() ?:
  NaviSession 真流）、宿主 ✕ = onStopNavigation 实验分支停引擎、ticker navi OR
  实验态（navigationStarted 随之点亮宿主 ✕ + 行程卡 5s 快照刷新 + 停 →
  navigationEnded）、顶栏导航形态 OR 实验态、自绘整卡回归 hostTripCard=false 纯
  兜底。debug 允许的通道仅限：配置旋钮、模拟 GPS、EMULATOR 移动、渲染层替换
  开关；下一轮重构方向 = gate 收敛为纯渲染层替换（MapView ↔ AMapNaviView），
  导航会话/算路/模板全走 release 逻辑。⑬相机三态上 VD（三转换全链日志实证）：
  FOLLOW→NORTH = setNaviMode(NORTH_UP)+recoverLockMode；NORTH→OVERVIEW 门控在
  cycleCameraMode 的 NaviSession.isActive（实验态须 OR 旁路否则全览进不去——
  「全览失效」根因）；OVERVIEW→FOLLOW = setNaviMode(CAR_UP)+recoverLockMode。
  **SDK 全览是暂时态**：displayOverview() 后约 1min 引擎自动回锁（isRouteOverviewNow
  自翻 false），非自绘版粘性 toggle；产品要么接受自动回锁、要么全览态周期重发
  displayOverview。⑭SDK autozoom 语义（高速窗 184 CAR_UP 样本、零交互污染）：
  **按道路等级分曲线**——城市 90km/h→zoom 17.4（拉近）vs 高速 90km/h→13.4
  （拉远），与自研 AutoZoom（纯速度档位+高速下探）设计相反；高速直行（icon=14
  全程无机动）基线 13.4 稳 + 周期性缓浮 14.3~15.3（30~94s 周期、tilt 同步
  27.5→38.6），浮升与 link 边界相关性弱（5 段只 2 段对上）= 道路上下文驱动的
  相机「呼吸」；**无「直行路口不缩放」粒度 API**（AMapNaviViewOptions 全 38
  setter + AMapNaviView + NaviSetting 已全扫：仅 setAutoChangeZoom 总开关 /
  setAutoZoomRange 区间钳 / setZoom / setLockZoom；ZoomInIntersectionView 是
  路口放大图位图控件、非相机缩放）。抑制杠杆 = setAutoZoomRange 收窄（如
  12.7~14.0 钳尖峰保基线）或 setAutoChangeZoom(false)+setLockZoom 全冻结。
  ⑮EMULATOR 高速稳定性：恒速 90 无切换跑穿三元桥→T3 ~20km 全程不冻（速度切换
  疑似城市路线冻结诱因，长途回归用恒速）；info 流慢热实测可达 ~4min（期间卡片
  零值，勿误判接线失败；loc 流通常先到）。
  ⑯**SDK 锁车失效 = follow 健康探针自愈（2026-12-31 加固，`sdkFollowHealthProbe`）**：
  v0.31.3 修掉已知打断源（进场竞态：`syncSdkCamera` 的 mapLoaded+初始定位+视口稳定
  三闸、2s settle + 1.5s zoom dwell、锚点 8px 死区；全览回跟随先 re-seed 相机再
  recoverLockMode），但 SDK 锁对外部相机 poke 的脆弱性无法穷举——探针兜底：ticker
  SDK 分支每 1s 把车位投影到表面坐标对照锁车锚点（`lastCenterX/Y`），偏差 ≥150px
  （远大于锁动画滞后 ~10px）持续 5s 判锁失效，重发 `setAutoLockCar(true)+
  recoverLockMode`（幂等）自愈；warn 日志「SDK follow diverged」留痕——若反复出现
  即 SDK 内部锁死亡证据（判误报先确认 followPaused/全览/选路/settle/渲染暂停窗口
  是否被跳过）。渲染暂停（surface 断开/手机前台）相机合法冻结不判。手机端对齐：
  `mapReady` 翻转后重发一次 `setCameraMode`（构造期 recoverLockMode 可能被未就绪
  的 map 吞掉——进场武装一次性的残余缺口）。
  ⑰**地库/隧道启动导航白屏（2026-12-31 真车实录，已修）**：无 GPS 环境 startNavi
  → 引擎无定位流 → ①车标不渲染；②ticker `coord==null` 不驱动 moveCamera；
  ③`liveFollowFix` 三级回退 freshness 窗口仅 5s 全空；④activeFlow 首调
  syncSdkCamera 又早于 mapLoaded 早退——四路合围 = SDK 相机停在默认位 = 白屏，
  直到露天首定位才见地图。修复三层：①`syncSdkCamera` 种子回退**算路起点**
  （`routePoints.first()` = 最近可信车位，算路时刚过 60s/精度门控）——底图+路线
  立即可见，锁武装后引擎首定位无缝接管（起点≈车位跳变微小）；②configureSdkMap
  mapLoaded 翻转即调 syncSdkCamera；③ticker 在 `navi && coord==null` 时 250ms 幂等
  重试（`CarMapControl.retrySdkCamera`）。**占位车标**（`pendingCarMarker`）：无 fix
  窗口在 SDK 视图 map 上自绘 billboard 箭头（`sdkArrowIcon` = 与 setCarBitmap 同尺
  寸；zIndex 999；朝向 = 路线首段行进方向 `routeDepartureBearing`，billboard 屏幕
  角 = 朝向 − 相机 bearing）——自绘时代「箭头持续显示」语义的回归；首 fix 到达由
  moveCamera 移除（真车标同帧交接）、停导航清除；SDK 车标由引擎定位流驱动无注入
  口（setExtraGPSData 仅巡航，TBT 不可注入）是此占位存在的原因。模拟器实证：相机
  种子/重试/武装链全过（EMULATOR 引擎首 fix 延迟窗口内 `SDK camera mode=FOLLOW`
  早于首 fix 8s，行驶全程探针静默）；liveFix 非空时正确跳过标记。**占位标记的
  创建/清除分支未在模拟器跑通**——`geo fix` 使系统 GPS 恒新鲜（liveFix 永非空）、
  关定位又饿死算路起点（60s 窗），无 fix 窗无法在模拟器构造；真车地库回归时看
  logcat `pending car marker at` → `cleared by first fix` 全链。手机端本就
  lastKnown 种子（maxAge 不限 + 40m 精度门控）无白屏问题。
  旧入口 `AmapNaviPage.showRouteActivity` + `AmapNaviParams` +
  `setNeedCalculateRouteWhenPresent(false)` 仍有效（备用 `NavigationLauncher`）；
  其 `INaviInfoCallback.getCustomNaviView/getCustomNaviBottomView` 注入的是 SDK
  布局里的三个 FrameLayout 容器（实测曾不显示，未复验）。巡航可复用同构：
  `AMapNavi.startAimlessMode` + AimlessModeListener。
- **模拟器定位被海外权益拦截**（fake 基站海外 MCC → `INSUFFICIENT_ABROAD_PRIVILEGES`）：
  用 `setLocationSource(systemGpsSource(...))` 直读系统 GPS；TBT/巡航用 NaviSession 位置源。
- **manifest 必需**：`APSService`（`com.amap.api.location.APSService`）、`WAKE_LOCK`、
  `ACCESS_WIFI_STATE`、`CHANGE_WIFI_STATE`，缺任一则定位静默失败。
- **MapView 生命周期 = 全局单例 MapHolder**：引擎 `onDestroy()` 后重建极慢（模拟器
  40~90s 灰底，真机切屏同样有空白窗口）。三屏经 `MapHolder.acquire()` 复用同一实例，
  `reset()` 在 AndroidView factory 中清覆盖物/监听。**离屏绝不 onDestroy**，仅
  MainActivity 销毁时 `MapHolder.destroy()`。勿改回每屏自建 + onDispose 销毁。
- **edge-to-edge**：顶部组件必须 `statusBarsPadding()`（状态栏触摸区吞点击），底部卡片
  `navigationBarsPadding()`。
- **限速无 API**：限速取自电子眼数据（车速环超速判定基于此），无路段级限速流。单点 =
  `updateCameraInfo` 的 `getCameraSpeed()`（**勿用已废弃的 `getSpeed()` 数组——仅区间类型
  才有值，旧实现单点限速实际取不到**）；区间测速 = `updateIntervalCameraInfo` 专用回调
  （第三参是 `CarEnterCameraStatus` UNENTER/ENTER/LEAVE，**不是距离**）。区间语义仅走语音
  （`GuidanceController`：接近/进入/剩余 1km·500m 梯级/均值超限；文案含"区间测速"→
  `classifyVoiceText` 优先归 **SPEED_LIMIT 限速提醒开关**管控，单点测速仍归 CAMERA）；
  **车速环视觉不分区间（用户定稿）**，`limitKmh` 区间激活时 = 区间限速、清除后回落单点池。
  两边界：**中途汇入只扫到出口**（startCamera=null）→ 区间语义不成立、出口限速降级普通
  池；**中途驶出**（LEAVE）→ 区间态一律清除（部分路程的均值/剩余保留会误导）。完整进入
  （先 UNENTER 后 ENTER）`averageKmh` 才可信（SDK 均值跟踪基线）；巡航态无区间回调为 SDK
  硬边界。
- **内部道路偏航重算循环 → 播报降噪（`InternalRoadMute`，用户定稿）**：小区/园区内部路
  被停车占道时引擎反复重算同一条路（SDK **无**偏航重算控制 API，`AMapNavi`/`NaviSetting`
  全量方法核对过），每次重算播「已重新规划路线」+ step 重置触发合成播报 = 风暴。官方判定
  信号在 **`AMapNaviLink`**：`getOwnershipType()` 0公共/1内部/2私有/3·4停车场道路
  （9.6.0+ 仅驾车）、`getRoadClass()`==5 县乡村内部道路；当前 link 由 `NaviInfo.curStep/
  curLink` 全局索引从 `navi.naviPath` 解出（`NaviSession.currentLink`，与 linksAheadInStep
  同源运算，越界=盲窗）。进区 = ownershipType≠0 / roadClass==5 / 路名空或「无名道路」
  **任一命中（平级 OR，无距离门控——任何时候在内部道路都降噪）**；出区 = 三信号同时
  转正（非对称防门禁边界抖动）。区内：重算类文本（偏航/重新规划/新路线/改道）**只播第
  一次**（引擎原文，之后静音到出区；到达/安全/电子眼/限速照播）；转向类（引擎详细原文 +
  简洁合成）**共用 10s 节流锁**（`allowTurn`，跨来源单一额度）。出区 = **强制播报当前
  机动**（`GuidanceController.exitGuideText`：「X米后右转」/机动 <30m 时「前方右转」，
  简洁/详细都播，详细模式与引擎播报可能重复=接受，提前告知优先；`markTurn` 压制紧邻
  复读）。区内时长 <5s 的毛刺进出不出事件。偏航到重算完成间 `curLink` 是旧路线残影 =
  盲窗（读不到不退出，路名兜底维持）。进/出区日志带 own/class/road 三值（真车验证走
  哪条判据；若 ownershipType 全覆盖可删路名兜底收窄误伤）。
- **底图字号**：车机 MapView 几何缩放 `MAP_VIEW_SCALE=0.6`（按 1/SCALE 尺寸布局 +
  pivot(0,0) scaleX/Y），地名缩到接近卡片字号。全部补偿链：线宽 `glw()`、徽标/箭头位图
  ×1/SCALE、`setPointToCenter`/bounds 留白 ÷SCALE、`hitRouteLine` 的 toScreenLocation
  ×SCALE；`MapHolder.reset` 归 1 供手机屏复用。GL 表面超 2048 时 `mapViewScale` 按
  `max(0.6, W/2048, H/2048)` 抬高（真车 1920 宽会超 buffer 上限、右侧裁切）。
  冷建地图在 GL Surface 挂载前用 `setCustomScreenDensity` 按 16sp 的副标题标尺校准：
  `16sp 的像素数/16 × 1.20/mapViewScale`，使渲染缓冲区尺寸不决定字形大小。
  SDK 参数只在引擎创建时读取；保留热换 Surface，Compose 和宿主仍使用原有 VD dpi。
- **VD 密度对齐宿主 dpi**：VD 密度跟随 `SurfaceContainer.getDpi()`（异常兜底 160），
  引擎地名/Compose dp·sp 与宿主 chrome 同基准。`px==dp` 仅密度 160 成立，三条换算边界：
  ①Compose 叠加层 metrics 经 `CarScreenMetrics.scaledBy(160/D)` 归 dp；②`handleClick`
  事件 px ×(160/D) 转 dp 再比几何（`hitRouteLine` 例外 = 引擎投影即表面 px 原值）；
  ③相机/取景/投影链路恒表面 px。线宽/徽标/箭头 = dp 语义（×`densityFactor` ÷SCALE）。
- **MWCT（MapWithContentTemplate）引擎覆盖物/相机不可靠**：该模板态新增覆盖物不进渲染层、
  `newLatLngBoundsRect` 取景跳国家级视野 → 选路图形改 Compose Canvas 自绘
  （`SelectGraphicsLayer` 逐帧重投影）；取景统一走手动可见区拟合 `fitPathsToVisible`
  （bbox 米跨度 ÷ 可见区像素 → log2 换算 zoom；锚点后置 `setPointToCenter` + 同步
  lastCenter 账本）。勿依赖引擎 fitter。选路模板 = MWCT（自绘 Surface + 宿主侧栏
  ListTemplate 旋钮行）；预导航 refit 取 `selPaths` 缓存（引擎 routePaths 空会清缓存）。
  竖屏选路专用 `routeSelectViewport`：宿主报告贯穿全高的左内缩，但短列表下仍有全宽地图。
  下方空间足够时按该区域的宽高和中心重新取景，相机和编号同源；下方被遮挡时回退右侧。
  选路取景与编号使用宿主报告的原始可见边界（不套跟随态的内缩阈值），媒体窗口展开或
  收起时用缓存路线重新拟合；预览本身不重新取景。
- **宿主 SearchTemplate 键盘**：`setShowKeyboardByDefault(false)` 不自动弹；点搜索栏/
  麦克风唤起 = 宿主焦点固有行为（app 层不可抑制）。
- **选路两步确认**：进入选路屏时全部路线等权显示；首次点路线行（触摸或旋钮
  按压）只高亮该路线，再次激活同一行才提交并关屏。旋钮转动由宿主移动焦点，
  不派发地图预览回调。`CarRouteSelectScreen` header 挂 BACK（2026-12-31 真车反馈：纯触屏
  车机无宿主返回控件，取消选路被卡死——触屏可用性优先于旋钮初焦一格格的顺序，
  代价 = 旋钮初焦先落 BACK、多转一格到路线行）。
- **多路线**：`calculateDriveRoute(..., DRIVING_MULTIPLE_ROUTES_DEFAULT)` 的 `naviPaths`
  原点锚定，行驶中 `allLength/allTime` 不刷新。导航前 `selectRouteId` 正常；导航中
  `selectRouteId` / `selectMainPathID` 会造成引导流停滞。手机导航面板仍经 `recalculate`
  表达换路意图（同一结果或选项 <2 时轮换策略重试一次）。**车机途中选路**改用
  `independentCalculateRoute`，只计算备选，不改变当前引导。当前路线按机动所在段截取，
  距离/耗时来自实时剩余量；按有向道路与机动顺序合并重复路线，推荐仅标记不预选。
  用户两次激活备选后才停止 SDK 的旧引导，通过 `selectRouteWithIndex` +
  `startNaviWithPath` 启用所选路线组；应用导航会话保持活跃，并同步实际路线 ID。
- **`calculateDriveRoute` 参数顺序陷阱**：3 参重载 `(to, wayPoints, strategy)`（无起点，
  隐式当前位置；把 from 传进去会算出往返环）；4 参实际语义 `(from, to, wayPoints,
  strategy)`——途经点是第 3 参，按列表顺序生效。勿按官方文档 `(from, ways, to)` 写。
- **车道条高亮 = 引擎逐车道推荐为主 + 距离判定兜底**：`AMapLaneInfo.isRecommended` 是
  引擎对"该路口走哪条道"的原话（路口作用域、不受机动远近干扰）→ 推荐车道整箭头高亮；
  机动点路口且推荐含机动方向时仅高亮机动分支；矛盾抑制（车道组无人能执行机动方向，
  如窄路借道形态）→ 照常显示但 `laneBarMisleadsManeuver` 全灰（用户定稿：借道由用户
  自行判断）。引擎零推荐才兜底：`curStepRetainDistance − curLinkRetainDistance` ≤ 分档
  容差（转向 70m / 掉头 140m）= 车道条路口即机动点。**旧 link 计数判据（linksAhead≥2
  =途中）已证不可靠**，仅 linkRemain 缺失时最后兜底。
- **宿主 chrome 契约（car-app 1.7.0）**：`RoutingInfo`+`TravelEstimate` 让宿主渲染复合
  行程卡（名称+时间大字+距离·ETA+自带 ✕，旋钮可焦）。**`hostTripCard = true` 定稿启用**
  （真车形态曾失控，回退启用后以宿主卡为准）；自绘整卡四钮仅在 `hostTripCard=false`
  兜底。✕ = `NavigationManagerCallback.onStopNavigation`，app 须先 `navigationStarted()`。
  机动卡/车道条自绘；结构化 lanes 必须同时 `setLanesImage` 否则 `IllegalStateException`。
  **转向卡宽/字号（2026-12 三轮定稿 + 多车型约定，勿回退）**：①卡宽**不随
  `carUiScale` 缩放**——恒等于路程卡/宿主卡宽（`turnCardWidth`：常态 240 / 宿主卡列
  = insetLeft−10，**宽度运行时跟踪宿主、逐车型自适应**；字号放大错同步卡宽 = 曾
  错形态）；②字号 24/24/12sp，对齐**宿主 title 的 sp 档位而非固定 px**（宿主卡字体
  随车型密度/版本变化且不可探测；按 car-app 密度契约宿主 chrome 与 app surface 共用
  dp 标尺，D=160 校准点 CJK 墨迹 22px = title 实测——数字 ≈0.72em 天然偏矮，距离行
  靠蓝色维持主视觉）。跨车型机制：如实报密度 → sp 档自动跟随；逻辑密度<物理（实车
  偏小根因）→ carUiScale=160/D 补偿；个别车型 → amapilot_car_ui_scale 手动档微调。
  曾 28/19/14 一瞥可读档实车偏大已废。验证法：DHU 截图 + 像素探针测字形高度
  （路名 23px ≈ title 22px）与卡缘对齐（vision subagent 或 zlib 手解 PNG）。
- **右竖排（mapActionStrip）三态统一 = [zoom+][zoom−][相机三态 toggle]**（旋钮可焦）。
  相机 toggle 纵列最下 = 导航中跟随/北向上/全览循环，巡航只循环跟随/北向上；**拖偏态优先回默认视角（2026-12
  定稿，三态统一，勿回退成只有 FOLLOW 回正）**：任何态被用户拖图/缩放偏离该态
  标准视角（`followPaused`/`overviewPanned`）→ 第一次激活回该态标准视角（跟随 =
  斜向车锚点、北向上 = 正北 2D `enterNorthUp`、全览 = 重取剩余路线 `refitOverview`），
  第二次激活才切换模式；未拖偏直接循环。**切态平滑（2026-12 定稿）**：跟随中切
  北向上只切模式不动相机（`enterNorthUp(relocate=false)`），ticker 下一拍 250ms
  渐转正北、箭头随实际相机 bearing 同步渐转；拖偏回正/闲置回正/空点回正/从全览
  切入 = 瞬跳落位（`relocate=true`，回中要快）。北向上拖偏闲置 30s 自动回正**仍是
  正北**（`resumeFollowIfIdle` 走 `enterNorthUp`，勿降级回斜向）；导航态点地图空处
  同语义（全览空点/胶囊 = 退出全览回跟随，保持不变）。手机 TBT 相机 FAB 同语义
  （`PhoneDrivingScreen`，`recenter` 本身按 mode 落位、animate 平滑）。**车速环 = 右下·竖排左侧**：
  `speedBadgeX` = 竖排左缘−8−56、同底锚，副窗口随竖排左滑不重叠；`speedBadgeFits`
  极窄守卫。
- **导航态顶栏 = 按功能独立钮**：[⑂ 选路][📍 途经点][⚑ 改目的地][⚙ 设置]（旋钮焦点环
  直达，宿主 4 动作硬上限）；静止自动隐藏；取消 = 宿主卡 ✕。透明图标隐形槽已证伪
  （宿主焦点系统跳过透明动作）；自绘像素进宿主焦点环 = 进程边界不可能。
- **设置/选路 = OsmAnd 式半屏**（MWCT + 内容 ListTemplate，地图保持可见）：设置 =
  [路线配置·当前 ›][音频播报·当前 ›] 二级（四 toggle / 播报模式三档 radio + 内容三
  checkbox，即存即关、与手机同源 Prefs）；选路 = pushed 屏，两步确认后关屏 + pop。
- **ActionStrip / mapActionStrip 硬上限 4 动作**（超限宿主 `validateOrThrow` 抛异常
  杀进程）。"≥1 动作"仅 NavigationTemplate 强制（空/省略 → 模板失败 → Surface 不派发）；
  **MWCT 可整体省略 ActionStrip**（勿挂无功能占位钮）。
- **搜索屏 = 顶置搜索栏首页 + 二级半屏**：首页 =「我的地点 ›」入口行**置顶** +
  历史**地点**行（不记搜索关键词——用户目标始终是地点）+「附近 ›」入口行；
  输入/手机中继切结果态（导航中置顶途经点开关行）；行点击 = 记地点历史 +
  发起导航/加途经点后 pop。
- **`AMapTrafficStatus.linkIndex` 是 link 索引不是坐标索引**：路况分段染色必须经
  link→坐标偏移表换算（`NaviSession.routeLinkStarts`，steps→links 展平+比例缩放），
  否则色带整体错位。
- **定位 course 的三个真值陷阱（2026-12 真机诊断实录）**：①`getLastKnownLocation` 种子
  回放带着**上次移动时刻**的 bearing/speed（可能几小时前），直灌监听链会冒充实时
  course——浏览扇形被早晨的 16.4° 冻了一整天；`SystemLocations.request` 回放前清零
  bearing/speed。②course 有效 = bearing 在值域 **且实际在移动**，阈值 **1.0 m/s**
  （步行 1.4 m/s 必须覆盖；写成 1.5 会把步行踢回传感器 = 手持姿态 ≠ 行进方向）。
  ③静止时 GPS fix 会保留上次移动的 bearing（此时无意义）→ 传感器实时接管扇形
  （HeadingSensor 15Hz 流 + `fixBearingValid` 闸门，扇形转动需要 ground overlay
  bearing 实时写）。TBT 箭头/相机航向 = `AMapNaviLocation.roadBearing`（道路朝向）
  优先于 `bearing`（行进 course）：车态吸附道路平滑优质，**步速下道路匹配差**
  （诊断中，`navi` 探针带 `spd=/b=/rb=`，步行实测后用
  `scripts/locfix-analyze.py` 按 `spd` 分桶判读 |b−rb| 偏差）。2026-12-01 真车
  复盘：当日「引擎定位流死火」观感 = 扇形冻结被误读成定位失败（传感器实时接管
  上线后真车全程位置流正常、prewarm 开）。
- **FixLog 写入方探针（`adb logcat -s LocFix`，`map/LocationSources.kt`）**：真车
  「停车回起点 / 导航冻起点」类回归的判读器——进程内每个向位置流/地图定位层写
  坐标的调用点按 tag 留痕（`navi`/`engine`/`sys`/`mapLayer`/`seed`；首条必记，
  此后 ≥10s 或位移 ≥100m 必记 = 任何跳变/写入方交接都落日志），**停车后谁在写
  起始坐标即缓存持有方**，无需推理归属。判读用 `scripts/locfix-analyze.py`（跳变
  事件 + seed 清单 + navi 探针速度分桶）。真机抓取注意：走出 Wi-Fi 范围须设备侧
  采集（`adb shell 'setsid logcat -s LocFix … > /data/local/tmp/x.log &'` 随
  adb 断开存活；勿把 `pkill -f` 与启动写在同一条 shell——命令行含目标串会自杀）。
- **已走灰线边界 = GPS 窗口化投影为主、引擎 remain 兜底**：`projectOnRoute` 把车位投影
  到路线弧长（连续、与箭头同源），搜索限上一拍边界 ±250m 弧长窗口（全局最近点在掉头段
  有歧义，会吸到对向段）;垂距 >60m = 偏离，退回引擎 traveled-based
  （`grayTraveledBoundary`，首帧锁存基准）。**引擎 t=0 `routeRemainMeters` 比几何弧长
  系统性短 ~300m，勿直接当弧长**（灰线开局超前箭头）。统一棘轮（只进不退+速度帽）。
- **路线转角圆滑 = `RouteSmoothing`（2026-12 真车反馈：转向处折线生硬；定稿 = 全部
  转角统一一个小弧，到路口即一折）**：引擎路线在路口通常只有 1 个顶点，
  `LineJoinRound` 只圆描边外角、几何仍是两段直线硬折角 → 顶点两侧各回退统一的
  `CUT_METERS`（4m，受相邻段半长约束），用顶点作控制点的二次贝塞尔替换（G1 连续；
  横向偏离原顶点 = 0.5·切角·sin(θ/2)，直角 ≈ 1.4m）。线紧贴引擎给的车道级路线，
  不在路口里甩到道路标识/车道线上。**曾试过「切角按转角自适应」
  （缓弯 40m 长弧 / 直角 15m / 掉头 8m）——模拟器截图（世纪大道→商城路 45° 单点
  折角变成长弧）给用户确认后被否决：「不太对，不如统一小一点的弧度，直接一折
  结束」。统一 8m 版的放大截图用户仍觉偏大（「还能小一点，最好不遮挡道路标识/
  车道线」）→ 收到 4m。勿再按转角加大切角**；嫌大嫌小只调 `CUT_METERS` 一个常量。**只在绘制
  消费层换算**：车机蓝主线/路况彩线/灰线三层、手机 TBT、仪表屏、浏览预览统一走
  `smooth/smoothPoints`；`NaviSession.routePoints` 保持引擎原值——车道条
  `step−link` 差值判定、`RouteFollowGeom` 外推、选路屏命中测试不受污染。路况彩线经
  `Result.segOrig` 把平滑线段映射回**原始线段**定位 link（引擎 starts 是原始坐标
  索引；色带边界仅在转角内 ≤ 一两个采样点漂移）；灰线投影/弧长表建在平滑点集
  上——三层同几何保持「转角处灰线精确覆盖蓝线」。选路屏备选线（altLines）刻意
  **不**圆滑：命中测试几何与绘制必须一致。
- **覆盖物 zIndex**：polyline 带显式 z（车机路线/路况/灰线 10~12）时默认 marker 会被压到
  线下——箭头必须显式 999、终点 pin 30、途经点 31。
- **设置卡 SHA1 取 `signingCertificateHistory` 首项**：`apkContentsSigners` 首项在 Play
  签名包上是 Source Stamp 附加证书（错值 → 三元组无匹配 → **1008 INVALID_USER_SCODE**，
  底图照常 = 强误导）。控制台绑定一律以 apksigner/keytool 对安装包验签值为准。
- **车机跟随相机平滑**（`NavigationScreen` ticker, 250ms）：①外推速度 = min(NaviInfo 状态
  速度, fix 间位移速度 EMA)；锚龄帽 1.5s。②沿路线折线外推（`RouteFollowGeom`，偏线 >60m
  回退 bearing 直线）。③显示位恒速吸收（残差按 `4+车速×1.0` m/s；**系数必须 ≥1.0**，
  否则 >29km/h 失锁顿挫；>60m 直接吸附）。相机动画时长 = 帧周期（FOLLOW_ANIM_MS=250，
  长动画 = 减速曲线重启 = 速度脉动）；箭头 `TranslateAnimation+LinearInterpolator`。
  航向中值窗 2s + 32°/s 步进帽。稳态短路（目标未变不重发）。俯仰 70°，低速临近机动
  （≤500m 坡道 × ≤30km/h）上抬 55°（`maneuverLiftTilt`）。**高速提前量三杠杆
  （2026-12 真车反馈定稿，单一来源 `AutoZoom`，①档位化 + ②恒定化二次定稿）**：①zoom 高速
  下探——档 2/3（80~100 / ≥100km/h）0.7 / 1.5 级（120km/h = 14.2→12.7，MIN
  13→12），前方 ~600m→~1.7km（底图字号等比变小；**高速提前量全部由 zoom 承担
  ——车锚点恒定**，2026-12 用户定稿：车位置是驾驶空间参照，档间移动破坏参照
  稳定性）；②车锚点——`AHEAD_FRAC` **恒定 0.20 ×可见区高**（车恒在**当前显示面积
  70%** 位置——`aheadPx` 取 `m.bottom−m.top`（[CarUiGeometry.aheadPx] 单源），
  **勿用表面高 `m.height`**：mapCenterY 用内容中心，表面高混用只在横屏内缩≈0 时
  巧合成立，竖屏底部真遮挡（媒体卡 208px）下锚点沉进遮挡区（2026-12 竖屏冒烟
  实录）；横屏常态两值相等 = 零回归。
  **zoom 缩放/俯仰上抬/机动拉近，一切相机变化都不动它——逆投影前馈**（2026-12
  定稿）：前推米数每帧 = 相机目标到 `fromScreenLocation(相机中心下方 aheadPx 处)` 的距离，
  回中取消旧动画，按跟随姿态解算并直接落到车锚点，避免从拖偏后的离屏车位学习误差。
  zoom/tilt 不变的帧零误差、zoom 变化帧按 `2^Δzoom` 外推补一帧滞后；`anchorCorr`
  慢速比例修正（增益 0.2/帧、死区 1px、仅稳态窗口更新、单步 ±10% + 夹 [0.5,1.5]
  防大跳变死锁）只吸收残差。**根因** = 相机绕 target（取景中心处的地面点）做
  tilt 旋转，车箭头不在枢轴上——旧硬编码前推系数不含 tilt，tilt 变化时车漂移
  （真车调试实录「位置与倾角关联」）；**勿用纯积分伺服**：zoom 推拉期间是滞后
  追踪（每帧 ~4px 偏差→修正循环 = 抖动）。基线 2026-12 下移定稿：旧 48px=62%
  偏居中；**分辨率适配：
  分数基准跨分辨率形态恒定**——绝对 px 只在 800×400 标定成立，1920×720 上
  80px 仅 11% 屏高 = 车漂回居中；取景中心避让 `mapCenterY` 传 `aheadPx`
  （frac×屏高），车横向与底部卡片不重叠）；③机动拉近窗口起点按时间换算 `maneuverStartM = max(500m, 30s×v)`——
  固定 500m 在 120km/h 仅 15s 提前量（2026-11 纯距离版缺陷），120km/h = 1km
  起坡、低速 ≤60km/h 与旧版重合（60/3.6×30 恰 = 500m）。俯仰 lift 速度门
  30km/h 内窗口恒 500m，行为不变。**①连续渐变 → 档位 + dwell、②档位差异 →
  恒定（二次定稿根因）**：连续 ramp 把 GPS/引擎速度噪声（±2~5km/h）直通成相机蠕动（真车
  「动画不平滑」）→ 档界 [60,80,100] 档 0..3；`AutoZoom.GearBox` 状态机
  **稳定确认**后切档：升档 5s / 降档 8s 非对称（出高速视野晚收无害）、候选变化
  即重置计时（抖动/边界震荡不切）、提速穿越中间档不逐档切换（跨档直跳）、首帧
  按速度直定（中途接入无窄视野窗口）。切档后平滑过渡：zoom `approach` STEP
  0.3 级/s（1.5 级 ≈ 5s；车锚点恒定，切换只有 zoom 一个动件）。**前推米数
  换算 = 引擎投影实测（`measureMPerPx`，2026-12 分辨率适配）**：车位上方 100
  表面 px 探针的地理距离 → 米/表面 px，tilt 透视/引擎 zoom 基准/分辨率/dpi/
  scale 全自适应；旧硬编码 `156543×cos/2^zoom`（标准 Web Mercator）只在
  800×400@160dpi 标定环境验证过（`fitPathsToVisible` 取景拟合同因早已投影
  实测，前推是最后一处硬编码，已删）；实测失败沿用上帧缓存、首帧无缓存跳过
  该帧前推（一帧内恢复，勿回退系数）。GearBox
  有会话状态：车机 presentation / 仪表屏 / 手机 TbtScreen 各持独立实例。手机
  锚点仍是固定纬偏（TBT_OFFSET_LAT）未档位化，真车反馈再议。调试：
  `amapilot_follow_anim_ms` / `amapilot_car_tilt`（10s 缓存）。
- **全览取景 = 剩余路线（2026-12 真车反馈）**：行驶一段后展开全览应看「当前位置→
  目的地」而非「起点→目的地」。`overviewRemaining`（`auto/OverviewGeometry.kt`，纯
  函数）按已走灰线棘轮的弧长边界把展示层路线截成「车位所在段前一顶点 → 终点」
  （车位入框）；无投影/尚无进展回退全程。全览态行驶中剩余里程降到上次取景的一半
  且用户未在全览里拖图时自动重取景（`maybeRefitOverview`，半程一跳、3s 节流）。
  独立文件是因为 `CarMapDisplayKt` 文件级初始化触碰 Android 类，纯 JVM 单测加载不了。
- **用户相机持久化（`USER_CAM_IDLE_MS=30s`，手机/车机单一来源；2026-12 真车反馈：
  导航中拖动/缩放后被自动拽回）**：拖动或缩放后视角保持，直到——点回中钮，或连续
  闲置满 30s 自动恢复跟随（每次手势续期；显式全览/选路/步骤预览不参与超时）。车机
  两处根因：①拖动后 `follow=false`，宿主顶栏隐/显触发 `onVisibleAreaChanged` →
  `onSurfaceResized()` 旧逻辑无条件 `showOverview()` = 跳到整条路线取景（观感
  「被拖走」）——现在仅显式全览态才重取景，拖偏态保持用户相机；②手动缩放保持期
  原 15s → 同 30s。跟随帧使用按钮写入的目标 zoom，连续点按按目标累加，避免跟随动画
  以尚未到位的 zoom 覆盖缩放；拖偏态缩放保留当前取景中心。闲置判定在 ticker 的 `moveCamera` 里（`resumeFollowIfIdle`）。
  手机 TBT/巡航原本就是「拖动后保持到点回中」，补了同窗口的闲置自动恢复。巡航
  （车机）走同一 presentation，同病同治。
- **手机与车机主屏 SDK 导航缩放能力同步（2027-01-01 用户要求）**
  后续修改自动缩放、手动视角保持或相机恢复行为时，手机与车机主屏须同步检查和实现。
  自动缩放策略共用 `ManeuverZoom`，时间参数统一由 `navigation/UserCamera.kt` 提供。
  切态后等待 `SDK_CAMERA_SETTLE_MS=2s`，目标稳定 `SDK_ZOOM_TARGET_DWELL_MS=1.5s`
  后应用；地图就绪且渲染恢复后才允许下发自动缩放。手机拖动/双指缩放、车机拖动/缩放
  都按 `USER_CAM_IDLE_MS=30s` 保持用户视角，每次手势续期，手势进行中持续保护。
  显式全览、选路、步骤预览期间暂停自动缩放，并保持相应显式视角的退出语义。
  拖偏后相机按钮首次激活恢复当前模式标准视角，再次激活才循环三态；手机退出步骤
  预览时恢复 FOLLOW。原生手势改变实际 zoom 后须使已应用目标缓存失效，保证恢复时
  即使目标数值未变也会重新应用。自动缩放通过 `setLockZoom()` 下发，避免额外
  `moveCamera()` 干扰 SDK 跟随；显式切态落位先于 `recoverLockMode()`。
  修改后验证拖动/双指缩放、30s 闲置恢复、首次回中、三态和预览退出，车机覆盖横竖屏。
  2027-01-01 模拟器已验证手机拖动/双指缩放回调、约 30s 闲置恢复、手势续期、首次
  回中、三态及步骤预览退出；DHU 横屏 800×400/竖屏 700×1190 已验证三态与约 32s
  手动缩放恢复。Debug 构建和单元测试通过。手机模拟导航中途接车机曾出现会话位置跳回
  系统位、SDK 地图继续前进并触发跟随探针告警，经正常车机选路重新启动后未再出现；
  该接管异常及真车平滑度、路口箭头比例仍待验证。
- **SDK 导航低速视野与路口箭头（2027-01-01 速度注入回归）**
  手机与车机主屏共用 `ManeuverZoom`，城市速度档保持 zoom 16；低速/停车和机动切段
  维持该比例。高速档仍由 `AutoZoom.GearBox` 稳定确认，跨档每次最多一级、两次目标
  变化至少间隔 5s。曾经低速 8s 后 zoom 18、机动锁存放大造成 15→18 / 18→16
  在约 250ms 内跳变，已取消。地图大转向箭头宽由 `SDK_TURN_ARROW_WIDTH=6` 统一
  控制（原 12），手机与车机共用，深蓝小车标独立。`setLockTilt` 运行验证只改变锁相
  目标，SDK 后续跟随实际仍回到约 39°，动态俯仰方案未保留，勿只凭 setter 值宣称生效。
  EMULATOR `pauseNavi()` 冻结位置但保留先前速度，不能代替真实归零速度验证停车仲裁。
- **SDK 浮点缩放过渡（2027-01-01）**
  手机与车机主屏共用 `navigation/sdk/SdkZoomInterpolator`，速度目标仍由
  `ManeuverZoom` 提供。只在缩放过渡期间以约 33ms 周期、0.3级/s 提交浮点比例，
  位置取实时会话定位，保持过渡前俯仰与相机模式；完成后同步整数 lockZoom 并恢复
  SDK 跟随。直接在 SDK 锁车期间逐帧 zoomTo 曾被旧 lockZoom 回写，须在过渡期间
  SHOW_MODE_DEFAULT 临时交接控制权。手势/全览/选路/暂停/销毁取消插值，拖偏态
  手动缩放保留地图中心。用户要求先仅做浮点插值，整套自定义位置/航向/俯仰相机
  接管方案已撤下。模拟器45→90→25km/h实际相机记录171个小数变化帧，最大相邻
  zoom变化约0.060级。连续帧发现转弯时一次明显航向切换，过渡期位置/航向直接取
  SDK 会话值，真车交接平滑度与转弯帧均匀性仍待验证。插值锚点保留起始车位的
  实际屏幕投影，投影偏离 SDK 声明 anchorX/Y >150px 时延后尝试，防陈旧坐标把车推出屏；
  插值期间跟随健康探针暂停重发锁车。
- **SDK 夜间底图被刷新覆盖（2027-01-01）**
  昼夜必须同时同步 `AMapNaviViewOptions.setMapStyle(DAY/NIGHT, "")` 和底图 mapType，
  单独 `setNaviNight` 或 mapType 会被 SDK 默认 DAY 配置覆盖。共用
  `navigation/sdk/SdkMapStyle.kt`，手机/车机主屏/仪表屏均从各自既有昼夜源解析。
  车机样式缓存判定须核对实际 mapType 与 SDK MapStyle。手机初始化和恢复锁车时
  存在 mapType 已报 NAVI_NIGHT、GL 仍为日间的缓存窗口，地图就绪/主题更新/切态后
  显式重载普通昼夜类型再回 NAVI 昼夜类型；缩放插值完成交回 SDK 后同样重申。
  相机回调只在实际类型/配置不一致时修正，避免每帧重载。模拟器确认手机三态+
  速度变档+30s恢复保持夜间、DHU night→day→night可逆；仪表屏接线已编译，未接
  仪表 Surface 做本轮视觉验收。
- **AA 闪断重连 = 相机吸附到「活位置」**（`onSurfaceReattached`，用户真车症状
  「回到断开前位置再跳到当前」的修复）：断开期间 `mapView.onPause` 冻结引擎相机在断开
  瞬间；重连若直接刷冻结位（软闪断 = 闪一帧旧位；**硬闪断** = 宿主销毁 CarAppService →
  `resetCarState` 停巡航、relay 停 → 旧代码连刷都不刷，旧画面挂到新屏 ticker 首拍
  （1.5s 延迟）之后，且跳变过滤器把新位置连丢数拍——stale 流交错重置 streak，
  丢拍可远超 3 次 = 旧位长挂）。修复 = Surface 重挂时经 `liveFollowFix` 瞬移吸附：
  **活跃**会话流（须 isActive 门控——stop 后 StateFlow 残留断开前旧值，直接取会复现
  症状）→ 车机 GPS（relay）→ 系统 lastKnown（GCJ；真机 GMS 恒跟踪=当前位）→ 冻结位
  兜底；吸附前重置跳变过滤器（`lastPosTimeMs=0`+`posSkipStreak=0`，断流恢复语义勿
  让 300m/10s 规则丢掉吸附拍）。仪表屏独立 followTick 常驻 handler，断连期间照跑，无此
  病灶。DHU 验证：断连期 `adb emu geo fix` 移位（模拟器无人监听时 lastKnown 不更新=
  测试局限，真机不受影响；需 MainActivity 在前台监听 GPS 才能模拟新鲜 lastKnown）→
  重连首拍日志 `reattach snap to live fix (<GCJ>)` 即修复生效。
- **硬闪断重连后宿主管线须重新声明导航所有权（2026-12 修复）**：重连/宿主 rebind/
  手机先导航再连车机都会重建 NavigationScreen 与 NavigationManager 实例，宿主的
  `navigationStarted` 记账归零——`NavigationScreen.ticker.lastNavi` 勿初始化为
  `NaviSession.isActive`（活跃导航下首拍 `navi==lastNavi` 永不触发同步 = 宿主 ✕ 失效、
  `TripPusher.updateTrip` 按 manager 实例记账全被丢弃、行程卡/仪表盘/HUD 断流）；
  已改初始 false（语义 = 宿主已声明态），首拍自动补发 started。同一会话内屏不重建
  （软闪断不触发 onCreateScreen）不会重复声明。**硬边界（用户暂缓，勿误判已修）**：
  硬闪断 = 宿主 unbind 后进程失去前台凭证（manifest 无自有 FGS、MainActivity 真车
  导航时在后台）→ cached 被杀 → `NaviSession` 纯内存单例随进程消失 = 重连后导航丢失
  须手动重开。治本方案 = 导航/巡航激活期间挂 `foregroundServiceType=location` 前台
  服务（车机首发时 Android 14+ FGS 启动政策可能拒绝，须 try-catch 降级 + 多时机
  补试，真车验证），备选 = 导航意图持久化 + 重连自动重算恢复（30min 超时）。
- **停车态判定 = `StandstillGate`（2026-12 真车反馈：停车时车速环冒 2/5km/h 极低速
  + 车位小范围抖动）**：根因 = 静止时引擎/GPS 速度噪声 2~5km/h（多普勒/地图匹配）
  + GPS fix 游走 ±3~15m，外推与残差吸收都追噪声跑。速度证据优先级 = **车表轮速
  （`CarSensorRelay.speedMps` 活跃时 authoritative：停车恒 0 无噪声，紧迟滞 <3 持续
  2s 进 / ≥4 退，跳过锚点逃逸——静止 GPS 游走会误触；锚点逐帧刷新防通道切换陈旧）
  → 引擎/GPS 速度（EMA 迟滞 + 锚点逃逸兜底：很多车 Speed 通道 UNIMPLEMENTED、
  DHU 实测不推数据，纯手机导航无车源）**。引擎/GPS 路径参数：非对称 EMA（升 0.7/
  降 0.4，起步 ~2 拍退出不拖显示）、进入线 **5**（实测噪声上限——持续 ≥5 的蠕行
  EMA 收敛到速度值，永不进停车态；6km/h 蠕行经锚点逃逸 15m 退出后不重进）、确认
  2s。**导航态 speedKmh 由此对齐巡航态仲裁**：停车归零 > 车表（m/s×3.6 夹 ≥0）>
  引擎兜底（手机屏导航时 relay 未运行恒走引擎路径，行为不变）。车机确认停车后持有显示位、
  航向和相机使用的机动距离，退出停车态后恢复跟随；手机 TBT 保留 12m 显示位死区。
  判定只改**显示语义**（`state.standstill`
  + speedKmh 归零），位置流保持原值——灰线/到达/LocFix 不受污染。诊断：车机
  follow 日志带 `stop` 标记。
- **机动参照点 = 停止线（`NaviText.MANEUVER_LEAD_M=15` 基础值 + 按路口自动调整，
  2026-12 用户定稿）**：引擎机动点 ≈ 路口**中心**，驾驶空间语义的转向在**停止线**
  （进口道边缘、人行横道前）——「距机动」统一按停止线口径提前，方向卡倒计时
  （手机 TBT/车机/仪表盘 Trip `estimate`）/简洁播报触发与句式全走
  `NaviState.maneuverRemainMeters()`；秒数通道按当前车速折算提前量；剩余 <30m
  播「前方{动作}」（"0米后右转"不上口）。**state 保持引擎原值**——车道条
  `step−link` 差值判定、AutoZoom 机动拉近窗口不动；详细模式引擎播报时序 SDK 不
  开放播报距离配置、保持原样（该模式仅方向卡距离走停止线口径）。
  **自动调整（`maneuverLeadMeters`）**：引擎**不提供停止线**——实测红绿灯坐标
  （`AMapNaviPath.lightList`）与机动点完全重合、道路等级区分不出大路口（世纪大道
  与淮海中路同为 rc=7），唯一可用的是路线几何：普通路口的转向就发生在机动点上，
  大路口的路线在到达机动点之前就开始转弯（世纪大道→商城路：机动点前 45m 折 45°）。
  规则：从机动点（step 的 `endIndex`，勿用 `coords.last`/去重坐标——下标会错位）
  向前找最近 ≥30° 的折点，要求其后到机动点基本顺直（折角 ≤12°）；间距 15~60m 内
  时提前量 = 15 + 间距，否则 15。实测：世纪大道路口 60m、人民广场出弯 36m、一处
  高架匝道分流 74m，其余路口 15m。**属于几何近似**，模拟器地图不渲染停止线/车道
  标线，无法对齐真实停止线——真车反馈再校准阈值；`stepLeads` 日志列出各机动提前量。
- **v11 行为差异（全部必守）**：①引擎 GPS 不随 startNavi 隐式启动 → 导航/巡航都必须显式
  `startGPS()`，`stop()` 对称 `stopGPS()`；②搜索+定位模块隐私静态独立于 maps，须
  分别 `updatePrivacy*`（`AmapPrivacy.assert`）；③带 location+距离排序的关键字搜索退化
  为周边搜 → 主搜索用 city+cityLimit 恢复全城。
- **SDK 静态注入是进程级一次性动作，中段重放即杀人（2026-12 真车回归实录，勿回退）**：
  车机连接时进程由 CarAppService 冷启（AmapilotApp.onCreate 注入链已完成）、AMapNavi
  引擎定位流运行中；此时点手机 app 图标 → MainActivity.onCreate 重放
  `AmapKey.apply`（setApiKey 重置 SDK 隐私静态）+ `AmapPrivacy.assert`（updatePrivacy*
  直写定位模块静态）——运行中的定位客户端撞上静态翻转即死亡（AmapPrivacy 注释
  「未注入时导航位置流首 fix 后冻死」的运行中变体）＝真车症状「车连时点图标 →
  位置停止更新，结束导航后位置退回导航开始位置」。修复（三闸 + 陈旧值清理）：
  ①`AmapKey.apply` 同 key 进程内只注入一次（key 变化仍即时注入，注入后自带
  assertForced 自愈隐私）；②`AmapPrivacy.assert` 进程内幂等（`asserted` 标志，
  setApiKey 真注入时 invalidate 重开）；③MainActivity prewarm 车机连接态跳过
  （不建永不挂窗的引擎，见下方无窗口条目）+ onResume/连接态翻转统一
  `syncEngineRendering`（车连时手机引擎保持暂停=与「手机后台+车机渲染」已验证形态
  对齐，旧逻辑 resume 无表面引擎与车机抢渲染锁）；④`NaviSession/CruiseSession.stop`
  清 `_location` 残留 + `bestKnownPosition` 按 isActive 门控（对齐 liveFollowFix 既有
  规则，防「结束导航退回起点」类回跳）。验证：图标回归时 logcat 应见
  `AmapKey: same key already injected in this process, skip`，且 `LocFix` 的 `navi`
  标签持续面包屑（旧代码此点后静默）。各进程入口（AmapilotApp/MainActivity/
  CarAppService/ShareReceive）的注入调用保持原样——幂等化后冷启动行为不变。
- **AA 车机 GPS/车速 = CarHardwareManager（投影可用、逐车型可用性不同）**：Car App
  Library `hardware.info` 包（AA 6.7+，`RequiresCarApi(3)`，CarInfo/CarValue 带
  `@ExperimentalCarApi` 须 `@OptIn`）：`CarSensors.addCarHardwareLocationListener`
  （车顶天线 GPS，WGS84 原值）、`CarInfo.addSpeedListener`（车表 raw m/s，勿用 display
  值——刻意调高不作超速判据）。status UNIMPLEMENTED/UNAVAILABLE 必须处理（很多车不回传）。
  **两处硬前提（缺一即抛，均已实证）**：①基础 `androidx.car.app:app` 工件不含实现——
  必须加 `app-projected` 依赖，否则 `getCarService(CarHardwareManager)` 抛
  `IllegalStateException: not configured`；②车速监听需 manifest 声明
  `com.google.android.gms.permission.CAR_SPEED`（GMS 定义、protectionLevel=dangerous，
  装后需运行时授予；缺声明/未授予 → `SecurityException` → 车速路静默回落系统 GPS。
  真机由谁自动授予未验，留真车回归观察）。位置监听无额外权限（FINE_LOCATION 已有）。
  进程级单例 `auto/CarSensorRelay.kt` 中继（`NavigationSession` ON_START/ON_STOP 启停），
  **三层保护（DHU 全链实测）**：
  - 启动：宿主老/接口抛/车型未回传 = 流恒 null，全端回落手机系统 GPS，零行为差异；
  - 运行：停更 >8s watchdog 置 null（实测 8.2~8.9s 触发），消费端即时回落，数据回来自动升回；
  - 闪断自愈：AA 静默复位（双 bind/resetHosts，无 ON_STOP/ON_START 可挂——HostDispatchHealer
    同族问题）会吞宿主侧监听注册——「曾收到数据但停更 >15s」→ 退避 10s remove+add 重挂
    （上限 10 次防噪音、数据恢复清零；重挂会触发宿主重推初始回调 = 通道真正重新武装，
    实测 16s 触发、重挂后数据立即恢复）。正常闪断走 ON_STOP/ON_START 的 stop/start 重建
    （幂等 + 代际围栏防 stop 后在途回调竞写清空的流）。消费点：地图定位层
  `carAwareGpsSource`（车源优先，已替换 MapScreen/
  车机/仪表三屏的 systemGpsSource；TBT/巡航屏仍各自引擎/会话源）、巡航速度
  （`CruiseSession` 车表优先于系统 GPS speed）、算路起点兜底
  （`CarRouteStarter.currentLocation`）。AMapNavi 引擎位置注入口仅 `setExtraGPSData`
  （巡航在用），TBT 引擎流不可注入勿尝试。**DHU 2.0 实测边界（AA 17.8 宿主）**：
  位置通道完整可用——`location <lat> <lng> [acc_m] [alt_m] [speed_m/s] [bearing_deg]`
  全参数透传（含 speed/bearing）；Speed 独立通道（`speed <m/s>` 命令）**不推数据**
  （仅会话启动时一拍 status=UNKNOWN/raw=null，`fuel`/`odometer` 同哑）——车速通道
  只有真车能验。LocFix 诊断：`car` 标签（acc/spd/brg）+ mapLayer `provider=carhw`；
  `CarSensorRelay` 首条车速回调留 3 次诊断日志。
- **分享路径竞态**：`NaviSession.start` 可能先于算路回调（paths=[]），v11 引擎不会在
  迟到算路后自启 → isActive 悬空 = 幽灵导航（0/0）。自愈：`naviRunning` 标记 + 算路
  成功回调补 `startNavi` + 悬空态失败 `stop()`。key 注入收敛到 `AmapilotApp.onCreate`；
  算路起点 `CarRouteStarter.currentLocation` 需网络/融合兜底（室内 GPS lastKnown 为 null）。
- **手机浏览态相机两纪律**（2026-12 修复实录）：①SDK 定位层 `LOCATION_TYPE_FOLLOW`
  逐 GPS fix 把相机拽回我的位置——焦点飞行等**程序化相机移动前必须切
  `transparentBrowseStyle`（SHOW）断跟**（用户拖图/路线编辑态早有断跟，
  `LaunchedEffect(focusPoint)` 曾漏 →「选完地点不居中」；车机无此病：相机全程
  ticker 自驱，不开 SDK 定位层跟随）。②路线取景框**折线 bbox** 而非仅起终点/
  途经点（绕行段会裁出视野；与车机 3699c36 同语义先后修复——车机因 MWCT 态
  引擎 fitter 不可靠走 `fitPathsToVisible` 手动可见区拟合，手机非 MWCT 态
  `newLatLngBounds` 可靠，`drawRoutes` bounds 纳入全部备选折线点即等价形态）。
  新屏做地图相机/取景前先对齐本条与车机相机条目。
- **搜索结果含重复 POI 条目**（PoiSearch 推广/分页合并；Inputtips 同病）：结果列表以
  id 为 LazyColumn key → 重复项在**滚动组合到该条目时**抛 `Key was already used` 闪退
  （首屏正常、滑下去才崩，2026-12 真机实录 id B0MG7SH931 双条目）。防线在数据层单源
  `PoiSearcher.normalizePois`（同 id 去重 + 空 poiId 坐标回退 `poiCoordId`，与
  FavoriteRepository.fromPoi 坐标哈希同格式）；联想去重 `poiID to name`。任何新列表
  以 POI id 为 key 前必须走归一化结果。
- **室内地图（商场/地库平面图，2026-12 模拟器实测，SDK 11.3.300）**：①SDK 默认**不渲染**
  室内图，须显式 `AMap.showIndoorMap(true)`（已统一在 `MapHolder.reset` 手机三屏 +
  `CarMapDisplay` 车机两处）。②激活是**视野驱动**：视野中心落在室内建筑上且
  zoom ≥ ~18 才激活（`addOnIndoorBuildingActiveListener` 回调），与「车是否真的在建筑/
  地库里」无关——导航/巡航进地库的自动出图依赖引擎推算流 + 相机跟随把视野带进去。
  离开建筑 SDK 回调 null（poiid 空）→ 收起选择器。③`IndoorBuildingInfo` 字段直接
  public 访问；**floor_indexs 负值 = 地下层**（北京apm=[-3,-2,-1,1..6] ↔ B3..6F），
  activeFloorIndex 是**楼层值**非数组下标。④切层 `setIndoorBuildingInfo(完整副本：
  poiid+楼层表+目标层)`——SDK 11.3.300 内部强转回调对象的运行时子类，副本必须保留实际类型与建筑元数据
  （`selectIndoorFloor`）；直接 new 公开基类会触发被 SDK 吞掉的 ClassCastException，
  画面停在原楼层。2026-12-29 DHU 实证修复后 active=-3/B3 回调到达，截图显示编号车位。
  ⑤SDK 自带室内楼层 widget（View 层、**会进 uiautomator dump**，勿与自绘混淆）：
  `uiSettings.isIndoorSwitchEnabled = false` 关闭（MapHolder.reset + CarMapDisplay 已关）。
  ⑥`AMap.clear()` 清室内监听 → 挂载必须在 AndroidView factory 的 reset 之后
  （`observeIndoorBuilding`，同 armMapLoadedListener 约束）。⑦**楼层选择器 = 手机
  专用**（`IndoorFloorPicker` 左侧竖排 CenterStart——右侧被定位 FAB/车机竖排占满，
  与左下 SpeedRing 不冲突；**当前只接浏览态 MapScreen**，导航/巡航屏
  （PhoneDrivingScreen）与车机后续接入）；车机不做选层交互（驾驶中不宜触屏，
  自绘不进宿主焦点环）。地库**无 SDK 楼层定位**（GPS 地下无楼层语义）——选层以
  用户手动为准。⑧**驾驶态（导航/巡航）的室内图方案（留档未实施，2026-12 模拟器
  对照实测）**：**从未 FOLLOW 过的地图**（驾驶态从创建起 `LOCATION_TYPE_SHOW`）
  室内监听全链路死寂——底图类型（NAVI/NORMAL）、楼块开关、监听挂载位置
  （factory/DisposableEffect）、zoom 20 + 视野中心精确压建筑坐标全部排除（cam
  监听同位存活作对照）；**FOLLOW 过一段时间后切 SHOW 评估持续**（浏览态铁证：
  搜索点结果 → focus 断跟切 transparentBrowseStyle 即 SHOW → activate 回调在
  SHOW 下到达）——SDK 室内模块需要跟随模式武装一次（推测 FOLLOW 期间做室内
  数据/建筑匹配初始化），之后 SHOW 不停评估。接入方案 = `indoorPinned` 触发式
  切换（PhoneDrivingScreen/CarMapDisplay）：会话位置流断供 >10s（地库 GPS 失锁
  且引擎推算停发）→ 切 FOLLOW + 相机钉最后 fix 位（正俯视 zoom 20，apm 实测
  激活级别；位置流已死无相机抢夺冲突）→ 位置流恢复即切回 SHOW（防 SDK 逐 fix
  抢夺跟随相机）；**注意若引擎地库推算流活着，断供检测不触发，触发条件须改
  停车场 link（ownershipType 3/4）为主**；武装的持久性未测（FOLLOW 一次后
  SHOW 评估保持多久/进程级永久与否）。mapType 用 NAVI 导航底图（室内图渲染与
  底图类型无关的结论被监听模式变量污染，真车一并验证）。⑨模拟器验证技巧：双击缩放注入
  须**单条 shell 连发** `input tap x y; input tap x y`（两条独立 adb 调用间隔超双击
  窗口判定为两次单击）；双击以 tap 点为中心会把视野带走（3 次偏 ~400m）——先搜索
  POI 点结果（focus 相机保当前 zoom）再双击，tap 点避开 focus pin（双击会被 marker
  吃掉）；FAB 回中 BROWSE_ZOOM 15.5 < 激活级别，验证须双击到 18+。判据 logcat
  `-s IndoorMap`（activate/select 探针，map/IndoorMap.kt）+ dump 楼层文本；北京验证
  场：`geo fix 116.4053 39.9066`（WGS→GCJ 实测偏移 +0.0062 lng/+0.0014 lat）落
  王府井，搜 apm → 北京apm（B000A842O2，B3~6F 九层含三层地库）。切层实测：tap 3F
  → 高亮与商铺组（On昂跑/DIOR vs 1F 的 Apple/戴森）同步切换、渲染无加载痕迹。

## 开发规范

- Kotlin 编码规范 + Android 最佳实践；函数/类写 KDoc。
- 命名：类 PascalCase、函数 camelCase、常量 UPPER_SNAKE_CASE、资源 snake_case。
- 提交：Conventional Commits（`type(scope): description`，英语）。**用户未明确要求时
  不创建/推送 tag**（release 由 `v*` tag 驱动）。
- **仅文档/CI 类修改（CHANGELOG 补记、AGENTS.md、工作流脚本）直接提交 main 即可，
  不为此刷新 tag**——tag 重推会触发 4~5min 完整重建。已发版本若要补齐 Release 说明，
  走 Actions 手动运行 Release Build 并填 `release_tag`（notes 任务只改说明不重建）；
  tag 重推只在产物本身需要更新时使用（`action-gh-release` 对已存在 Release 只换产物
  不更新说明，build 任务已加 `gh release edit` 无条件同步——2026-12-31 实证）。
- **Release 说明 = `CHANGELOG.md` 对应版本段**（0.28.0 起英文书写，位于文件顶部）：
  发版前先在 CHANGELOG.md 顶部写好新版本的一段（Added / Changed / Fixed，必要时列出
  待真车验证项），与升版本号一起提交，再打 tag。`release.yml` 推送 tag 后经
  `scripts/release-notes.sh` 取出该段填入 GitHub Release 的说明；没有对应段落时回退为
  按提交类型分组的英文标题（以 "Automatic release notes" 开头）。补填已发布版本：在
  Actions 页手动运行 Release Build 并填 `release_tag`（如 `v0.28.0`），只更新说明、
  不重新构建。本地预览：`scripts/release-notes.sh 0.28.0 v0.27.1`。

## 关键配置

### API Key 与签名

- debug/release 共用 `keystores/release.keystore`（不入库；本机 SHA1 与凭据记录见
  `AGENTS.local.md`）。新克隆者自备 keystore 并为自己的 SHA1 申请 key：
  `keytool -genkeypair -v -keystore keystores/release.keystore -alias amapilot -keyalg RSA -keysize 2048 -validity 10000`
- CI：签名走 secrets（`RELEASE_KEYSTORE_BASE64/PASSWORD`、`RELEASE_KEY_ALIAS`、
  `RELEASE_KEY_PASSWORD`），未配置产出 unsigned APK。
- **key 架构 = Release 零内置 key**：release.yml 不注入 `AMAP_API_KEY`；全体用户自持
  配额（合规分析见 `docs/OPEN_SOURCE_COMPLIANCE.md`）。运行时覆盖支持
  （`Prefs amap_api_key_override`，`MapsInitializer/AMapNavi.setApiKey` 早注入）+ 首启
  `KeySetupScreen` 引导（换机捷径 = 导入 `.amapilot` 备份）；`AmapKey.bundled/isConfigured`
  为判据；车机入口无引导页（手机配置后 SharedPreferences 全局生效）。
- **配置备份** = SAF 导出/导入 `.amapilot`（`ConfigBackup`：AES-256-GCM 内置密钥、无
  口令 = 混淆级防护；文件自描述 + 白名单校验；刻意不用 Keystore——卸载即灭失、换机不可解）。

### 权限清单

```xml
<uses-permission android:name="android.permission.INTERNET"/>
<uses-permission android:name="android.permission.ACCESS_FINE_LOCATION"/>
<uses-permission android:name="android.permission.ACCESS_COARSE_LOCATION"/>
<uses-permission android:name="androidx.car.app.NAVIGATION_TEMPLATES"/>
```

## 常用命令

```bash
./gradlew assembleDebug   # 构建 Debug
./gradlew test            # 单元测试
./gradlew lint            # 代码检查
./gradlew clean           # 清理
```

## 已知问题

1. **AA launcher 不显示侧载应用**：AA 17.x `CAR.VALIDATOR` 只放行 Play 安装/Google 签名/
   白名单；侧载恒 `Package DENIED`。**唯一稳定解 = Play 内部测试轨道**
   （`docs/PLAY_UPLOAD_GUIDE.md`）。launcher **枚举**与会话**启动**是两条独立路径：
   validator 只门控枚举（侧载无 Play 凭证恒拒），DHU 直连/head unit server/车机自动恢复
   不走枚举 = 侧载调试一直可用。伪装 MEDIA 不可行（validator 交叉验证 desc/category）。
2. **v11 SDK 交换**：Maven 版 `navi-3dmap` 停在 10.0.800（仅 4KB 对齐，16KB 页设备
   dlopen 失败）→ 官网一体包 11.3.300（`Align=0x4000`），`scripts/fetch-amap-sdk.sh`
   + `.github/actions/setup-sdk` 拉取。**SDK 二进制勿 `git add -f`**。残留观察：path 级
   remain 虚高 ~500 倍仅模拟器 EMULATOR 复现，真机正常。
3. 百度坐标需转 GCJ-02（share 文本解析已实现自动转换）。
4. 部分车机兼容性问题。
5. 车速环超速红环依赖测速摄像头限速数据，模拟器测试路线无测速点不触发。
6. 模拟器冷启动定位初始化早于授权会缓存"无权限"，需授权后 force-stop 重启一次。
7. 键盘展开时 TBT 底部面板点击被遮挡（模拟器明显，真机影响小）。
8. 巡航引擎定位在模拟器被海外权益拦截 → 速度/统计改由系统 GPS 驱动（真机电子眼回调
   有效）。真机巡航 v11 仲裁（`CruiseSession`）：引擎流 3s 内活跃则系统 GPS 让位；
   真机速度单源系统 GPS（EMULATOR 用 NaviInfo）；network 粗定位 15s 内被精定位忽略。
9. 模拟器默认位置在海外，首个 GPS fix 大跳变，距离统计已加 >5km 过滤。
10. 自绘箭头：SDK 定位图标不消费注入 bearing → 透明化 SDK 图标 + Marker.rotateAngle
    + 自控相机。`rotateAngle = heading − 2×cameraBearing`（与官方文档相反，勿按文档写减法）。
    **cameraBearing 必须传引擎实际值 `cam.bearing`，勿传下发目标 b**（2026-12 修复，真车
    "北向上/全览箭头指向不符"根因）：相机动画 250ms 渐进/被中断（surface 闪断、ticker
    断流、模式切换跳变）时两者脱节，按目标算 = 箭头以"相机已到位"的假象渲染，错向可达
    2×差值（实测样本：heading=58、相机停 6°、箭头 308°≈反向）。用实际值则屏显恒等于
    heading − cam.bearing，箭头任何时刻随地图同步。DHU 三态实测：follow 0° / north
    58° / overview 58° 全吻合。
11. **模拟器 EMULATOR 无法到达**：终点前最后机动停滞循环，`onArriveDestination` 永不
    触发（卡 25~30m）。到达/巡航回归走真机实跑，或 `amapilot_force_gps_navi 1` +
    `adb emu geo fix` 沿路线注入（勿瞬移，300m/10s 跳变滤波；重锚 ≤250m 逐跳桥接）。
    2026-12-12 复现补充：引擎会播报「本次导航结束」并回调 `onEndEmulatorNavi`，但
    会话不收尾（`isActive` 残留 true、车机灰线/行程卡继续按旧状态跑）——同一根因。
12. **手机 TBT 低速时车与近处路线出屏**：AutoZoom 低速档 zoom 到 19.1，而车锚点仍是
    固定纬偏（`TBT_OFFSET_LAT`，未档位化）→ 车位和附近的路线被推到屏幕下方之外，
    画面里只剩前方百米（2026-12 模拟器实测，曾误判为「叠加层没渲染」——
    `TbtOverlay`/`MapHolder.reset` 日志可证叠加层已正确加入）。车机用 `aheadPx` 分数
    锚点无此问题；手机端待真车反馈再议。
13. **模拟器 GPS 模式引擎位置流冻结**：`amapilot_force_gps_navi=1` 时 `onLocationChange`
    只回到起点、随后停发（`startGPS ready=false`），`emu-drive-route.py` 的注入只到
    系统 GPS 层（`LocFix mapLayer` 正常移动）。原因未定位；需要可控车速/停车的回归
    改用 EMULATOR 模式 + 下面的速度/暂停旋钮。
14. **Release 构建挂死（2026-12-30 v0.31.3 实录，已修勿回退）**：tag 推送后 Actions
    构建挂 15~21 分钟只能手动取消（正常全程 ≤6min）。根因 = `fetch-amap-sdk.sh` 的
    curl 无任何超时（连 `--connect-timeout` 都没有），SDK cache miss 时 99MB 官网 zip
    跨太平洋传输降速/停滞 = 无限等待；代码 delta 是纯 Kotlin 小改不可能拖慢构建 3 倍
    （先排除这层再查网络）。已三层加固：①curl `--connect-timeout/--speed-limit
    --speed-time/--max-time/--retry-all-errors`（断流 90s<100KB/s 即杀并重掷路由）；
    ②release/CI/primer 工作流 `timeout-minutes`（挂死变成可感知失败）；③新增
    `sdk-cache-primer.yml` 每日在 main 作用域重建/保活 SDK 缓存——tag 推送只能
    restore 到 main 作用域缓存，此前无任何东西刷新它（CI 只走 PR/手动）；save 职责
    收敛到 primer 单点，`setup-sdk` 改 cache/restore-only（tag 作用域 save 是进 10GB
    LRU 的死缓存）。判读注意：run 日志网页版要登录，无 token 时看不了步骤级日志，
    只能靠 job 时长 + 本地复现推理。

## 构建与调试环境

> **本机特有信息已按两级收集**：
> - **amapilot 专属** → `AGENTS.local.md`（gitignored，本机独有，勿提交勿同步）：
>   JDK/Android SDK 路径、AVD（`amapilot_test`）与模拟器启动命令、keystore SHA1、
>   DHU 2.0/2.1 安装位置与宿主依赖等。加载机制：根目录 `opencode.json` 的
>   `instructions` 引用该文件——本机存在则随 AGENTS.md 一并自动加载，其他机器/CI
>   缺失即跳过，零副作用。
> - **机器级跨仓库** → 全局 `~/.config/opencode/AGENTS.md`（仅本机，所有仓库生效）：
>   WSL2/KVM、clash 代理、Gradle 镜像、unzip/pip 垫片、识图 subagent（vision）等。
> 换机搭建模拟器 + DHU 全链路照 `docs/SIM_ENV_SETUP.md`（keystore/key 迁移、AVD、
> AA 17.9 priv-app、特权白名单、faketime、连接链、故障速查）。AA17 特权白名单副本
> 已入库：`scripts/privapp-permissions-androidauto-aa17.xml`。
> 截图验证（通用兜底）：纯 Python PNG 探针 `scripts/dhu-shot-inspect.py`（zlib 手解：
> ASCII 粗览/--region 放大/--clusters 亮字簇）；Android 侧 `uiautomator dump`。

### ABI 说明（重要 workaround，勿移除）

x86_64 模拟器上 androidx 自带 `lib/x86_64/libandroidx.graphics.path.so`，PM 会选 x86_64
ABI 而不提取高德 ARM-only 库 → 地图渲染 `UnsatisfiedLinkError`。解决（已内置）：
- `app/build.gradle.kts`：`ndk { abiFilters += "arm64-v8a" }`（APK 仅含 arm64，
  PM 无从选错 ABI）
- so 压缩/提取：**全局 DSL `packaging.jniLibs.useLegacyPackaging = true` 驱动 AAB
  路径**（2026-12 恢复；AGP 把它写进 AAB 的 BundleConfig
  `uncompress_native_libs.enabled`，**manifest placeholder 的 extractNativeLibs
  只管 APK 路径、管不到 bundlePlay 出的 AAB**——实证：v0.23.4 AAB 的 manifest
  已是 true，Play 设备 APK 仍 mmap、安装后 lib 目录为空）。三变体（debug/release/
  play）manifest placeholder 保持 `true`（APK 路径一致，两者同值无冲突）。
- **play 曾用 placeholder 试图单独切 mmap（0.23.2~0.23.4）→ 真车引擎定位流死火
  已回退**：导航冻在起点 / 巡航停车回网络锚点；指纹 = `libapssdk.so`（高德定位
  native 库）mmap 直跑时自校验失败静默降级（GPS native 管线死、Java/HTTP 网络定位
  活）；模拟器 GPS 管线实测正常 = 摸不到出问题的融合路径。代价 = Play
  file-by-file 差分补丁只对未压缩文件高效，回退后 SDK so 字节不变也得全量下载
  （~80MB）；**高德官方确认 libapssdk 兼容未解压 so 前勿再切回**（切回须同时改
  DSL 与 placeholder，且必须真车回归导航/巡航定位）。**2026-12-01 真车实跑 v0.23.6
  （回退形态）确认闭环**：停车回起点未复现、全程定位流正常（含 prewarm 开）——
  mmap 归因成立、回归关闭。AAB 文件内部 so 仍 DEFLATED
  只是上传格式，Play 端按 BundleConfig 重新生成设备 APK。
- 差分收益的其他纪律（形态回退后仅对代码/资源部分生效）：SDK 版本不动（md5 pin）、
  少升 AGP/Gradle/Kotlin（重排全部 dex = 一次大更新）、资源增量式增删。

## 应用图标（已定稿）

方案 B「双路汇聚 Pin」（AA 双道路 + 目的地 Pin）：

- `drawable/ic_launcher_foreground.xml`（108 viewport）：双路 stroke `M39,82 L52,59`、
  `M69,82 L56,59`（宽 7、round、白）；Pin 头圆 (54,41) r12 + 尾三角 (45,47)(63,47)(54,59)
  + 圆孔 r4.5。**nonZero 环绕规则**：头圆与尾三角同为顺时针（重叠区并集填充），圆孔逆时针
  （镂空透渐变）。**勿改回 evenOdd**（重叠区被 XOR 镂空 = Pin 头悬空白块）。
- `drawable/ic_launcher_background.xml`：45° 渐变 `#4EA0FF → #173DA6`；
  adaptive icon（`mipmap-anydpi-v26/`，minSdk 26 无需 legacy PNG）。

## Android Auto DHU 调试

模拟器 + DHU 2.0 直连调试车机 UI（绕过 AA launcher 侧载限制）。一键脚本
`scripts/dhu-connect.sh`，时偏移 preload 源码 `scripts/dhu-faketime.c`。从零搭建见
`docs/SIM_ENV_SETUP.md`。

### 环境事实

- **DHU 2.0**（`extras;google;auto`，2022-03）是官方最新版，无更新。
- 模拟器 google_apis 镜像自带 AA **stub 只是 Play 跳转壳**（无 head unit server）。
- 完整版 **AA 17.9**（APKMirror `.apkm`）以 **priv-app** 装入 `/product/priv-app/AndroidAuto/`
  （`lib/arm64-v8a/` 必须完整 ABI 名，`lib/arm64` 不被 PM 识别 = 救砖手册见
  `docs/SIM_ENV_SETUP.md` §4.7）；**必须补特权权限白名单**（否则 system_server boot loop）。
- **AAOS 镜像不可行**（android-33 automotive 无 ARM 转译，高德 arm64-only 跑不了）。

### 每次连接链（脚本自动做）

1. `cmd role add-role-holder android.app.role.SYSTEM_AUTOMOTIVE_PROJECTION`（模拟器重启即丢）
2. `pm enable` FirstActivityImpl / VnLaunchPadActivity（manifest 默认禁用）
3. 补运行时权限 + 通知监听器（`cmd notification allow_listener`，注意 `$` 转义）
4. force-stop 后重拉 `DeveloperHeadUnitNetworkService`（**失败会话后服务楔死**）；
   **netstat 验证 5277 起来再继续**。**AA 17.8+ 无此组件（8.1 时代）**：改走 UI——
   AA 设置页（`adb shell am start -a com.google.android.projection.gearhead.SETTINGS`）
   滚到底连点「Version」10 次解锁开发者模式（确认弹窗 OK）→ ⋮ 菜单出现
   「Start head unit server」点击即监听 5277（解锁/开关态持久，重装 AA 才丢）
5. `adb forward tcp:5277`（重启即丢）
6. AA 设置页置前台（Android 14 BAL 豁免：首连要求 AA 有可见窗口）
7. 启 DHU（见下）

### DHU 两个致命坑（缺一即静默退出）

- **stdin EOF 秒退**：Console 线程读到 EOF 就 `requestQuit()` → `sleep 100000 | ./desktop-head-unit -a`。
- **GAL 证书过期**：手机端开发证书 2023-03-22 到期 → `LD_PRELOAD` `build/dhu-faketime.so`
  把进程时间平移回 2022（绝对值回退、增量不变）。
- **agent 环境后台进程组会被回收**：fifo writer 与 DHU 都要 `setsid` 包装。

### 负载与断连

全链路（模拟器 + 双地图引擎 + AA + DHU）负载高会断连：Ping timeout 风暴 → DHU 退出；
system_server 被压死（`DeadSystemException`）；gearhead 被杀（X connection broken）。
判据：`adb shell cat /proc/loadavg` 持续 < 10 才动手，< 15 才重建。1 vCPU 机器跑不动
（见 `docs/SIM_ENV_SETUP.md`），需 ≥4 vCPU。断连后重建整链（role/pm 状态保留，adb forward
与 server 需重做）。

### 车机模板约束（androidx.car.app 1.7.0 宿主实证）

- **AA18 release 包必须带 `createHostValidator().addAllowedHosts(R.array.hosts_allowlist_sample)`**：
  AA18 删除了 `TEMPLATE_RENDERER` 权限声明（空白名单唯一放行闸门），缺白名单 →
  `Unrecognized host` 拒绑 → 车机屏 "unexpected error"（debug 包走 ALLOW_ALL 故长期未暴露）。
- **冷启动 app→host dispatch 永久死 = 宿主双 bind**：宿主连发两次 `onAppCreate`，第二次
  `resetHosts()` 清掉已注册的 IAppHost → 搜索/设置/选路等模板屏全哑（地图看似正常）。
  自愈：`auto/HostDispatchHealer.kt`（+8s/+20s 探针 `getHost("app")` 为 null 即回写）。
- `PlaceListMapTemplate` 非 browsable 行必须带 `DistanceSpan`（`setBrowsable(true)`；
  Place marker metadata 不豁免，否则崩溃）。
- 地图类模板必须声明 `<uses-permission android:name="androidx.car.app.MAP_TEMPLATES"/>`。
- 车辆昼夜 = 宿主 Configuration uiMode night（`CarContext.isDarkMode()` +
  `onCarConfigurationChanged`）；底图解析 = 设置覆盖 > 车辆态 > 手机 uiMode；DHU 控制台
  `day`/`night`/`daynight` 可作回归。

### 车机音频通道

- **AA 按音频 usage 分流，导航播报不会自动走导航通道**：车机端有多路独立音频汇——
  媒体（音乐）、导航（guidance，车机自动压低其他音源）、语音搜索（语音助手，含反向
  麦克风流）、电话、铃声、闹钟、通知。分流发生在**手机侧宿主**：播放的
  `AudioAttributes` usage 是 `USAGE_ASSISTANCE_NAVIGATION_GUIDANCE` → 导航流，
  `USAGE_MEDIA` → 音乐流（AA 协议逆向实证：BetterAuto `AudioSinkChannel`/`CarAudio`，
  guidance 流即"car plays over its other sources, lowering them"）。
- **TTS 缺省 usage = USAGE_MEDIA**（AOSP `TextToSpeech.Engine.DEFAULT_STREAM =
  STREAM_MUSIC`）：不显式声明导航 usage，播报会被当音乐混进媒体通道——无独立导航
  音量、音乐不让路。**官方契约**（developer.android.com/training/cars/apps/navigation
  「Provide audio guidance」）：`AudioFocusRequest` 用导航 usage +
  `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`，播完归还。已落地 `VoiceSpeaker`：
  `setAudioAttributes`（走客户端 mParams，`speak(…, null, …)` 经 `getParams(null)`
  原样带上——AOSP 实证）+ utteranceId 匹配的焦点持有/归还（QUEUE_FLUSH 打断时
  旧 onStop 不误放新播报的焦点）。
- 语音助手走独立 voice-search 通道，与导航播报互不相干；DHU 控制台 `focus audio/
  nav/video` 是模拟车端抢焦点（测我方反应），与通道划分是两回事。
- 真车回归点：播报随车机「导航音量」独立调节、音乐自动压低（焦点让路 + 车端通道
  混音双保险）；手机本地该 usage 仍映射媒体流，单机音量行为不变。焦点被拒/延迟
  （他导航应用占用）时照常播报。

### 表面手势与模板派发

- **裸 NavigationTemplate 派发 `SurfaceCallback.onClick` 与 `onScroll`**（坐标与车机
  窗口 1:1）→ 自绘按钮真实可点、地图可拖。**MapWithContentTemplate 不派发**（曾致
  "昨天能拖今天不能"）。**三态统一裸 NavigationTemplate**，交互走自绘 + handleClick/
  handleScroll；宿主只留顶栏搜索钮（空 ActionStrip 抛异常 → 模板失败 → 不派发）。
- 表面 y>400（VD 高度）不落表面；宿主图标区优先于表面派发。
- `CarIcon.PAN` 宿主无响应（不触发 PanModeListener），勿放。
- 高负载时宿主回收 Surface（VD 消失、点击全哑）→ 重建整链。
- `onVisibleAreaChanged` 三态跳变且 ≠ 实体 chrome：扣除标称 padding(12) 后**只吃超出
  部分**；顶部按阈值（≤48 让开，>48 = 透明图标条忽略）；底部一律忽略；副窗口态
  （报告 ~22,34-464,376）还必须把取景中心挪进可见区（`setPointToCenter` 逐帧插值）+
  右竖排左滑。一刀切两方向都被用户否决过。
- ActionStrip 单动作右对齐 (756,42)；多动作 528/604/680/756 等距。DHU tap 偶发 miss，
  重试点位确认。
- 假阴性教训：下结论前 ①给动作入口层加日志 ②注意屏态污染（push 新屏后同坐标 tap
  静默）③重复 tap 排除 miss ④AA17 夜间主题调暗图标（亮度检测失灵，用功能探测）。

### 旋钮/焦点

- **DHU 必须 `-i hybrid`（或 rotary）启动**才开 dpad 通道（默认 touch 模式命令静默
  丢弃 = "零反应"误判根因）。`dpad rotate` = 域内焦点环；`dpad up/down` = 推杆跨域
  （dock ⇄ app 模板域）；`dpad click` = 激活。
- 旋钮可达集合 = 顶栏功能钮 + 右竖排三钮 + 宿主列表行（搜索/选路屏）；
  >4 选项走宿主列表容器（无上限可滚动）。
- 按键事件不达自绘窗口（Presentation.dispatchKeyEvent 无探针）；**交互设计必须给
  宿主控件留等价入口**。
- 宿主顶栏空闲自动隐藏，首次触摸仅唤醒（自动化 tap 双发；旋钮链连发 ≤1s）。

### 真机 + DHU

- Play 版 AA（实测 18.0）无需 root：AA app ⋮ →「Start head unit server」→
  `adb forward tcp:5277` + DHU **不需要 faketime**（证书有效）。手机先导航再连 DHU =
  真机续导验证。真机链路 AA launcher 能看到侧载 app（与模拟器 AA17 validator 不同）。
- **DHU 2.0 链路引擎覆盖物整层不渲染**（DHU 是 2022 调试工具）：底图/引擎内部路况/
  Compose 叠加层正常，app 添加的 polyline 不显示 → **勿为 DHU 把导航路线迁移 Compose
  自绘**；实车 AA18 路线渲染正常。该链路验证覆盖物类视觉以日志/手机端对照。
  **箭头屏幕位探针（`arrow screen: (x,y) d=(dx,dy)`，`adb logcat -s CarMapDisplay`）**：
  moveCamera 每帧下发新动画**前**投影箭头位到表面 px（读到的是上拍动画已走完的渲染
  稳态位）——跟随相机正确时行驶中箭头屏幕位恒定 = 日志静默（<1px 步进不记），抖动/
  漂移以 d= 列暴露；位移 ≥1px 才记、250ms 节流；判读用 `scripts/arrow-analyze.py`。
  2026-12 实测基线：`amapilot_force_gps_navi 1` + `scripts/emu-drive-route.py` 沿路线
  1Hz 注入——恒速 60km/h：337 采样 76% 步进 ≤2px；随机档（14~76km/h 重抽+限幅）：
  390 采样 77% ≤2px、**含显示位 60m 吸附帧在内箭头都稳在锚点**（相机与箭头同步跳变，
  耦合良好）。长直路整段静默；偏差段全部是启动收敛/转弯/引擎重算瞬态（2-5 帧回锚），
  个别单帧出屏尖峰 = 相机动画被打断的采样瞬态（下帧即回锚）。marker 在 DHU 可渲染
  （旋向 5b6f23e 曾视觉验证），此探针是精确数值通道。
- **DHU 2.0 宿主行程卡恒定深灰**：day/night 命令只改发给应用的配置、
  headunit.ini `uitheme` 只改宿主按钮/dock，行程卡均不变（恒深灰）。自绘层昼夜
  正常 → 非 app 缺陷（实车随车辆昼夜），勿据此回退 hostTripCard。
- 真机位置注入不可行（AMap 融合定位被 Wi-Fi/基站拽回；关 Wi-Fi 断无线 adb）→
  到达/巡航回归走模拟器 `emu geo fix` 或真机实跑。
- 真机导航中 `selectRouteId` 恒 false；UI 不跟随拒绝（见 NaviSession.selectRoute）。

### DHU 控制台

- **横竖双屏验证（2026-12 起约定）**：车机 UI/几何/表面类回归**横竖两屏都跑**——
  `DHU_PORTRAIT=1 scripts/dhu-connect.sh`（`-c scripts/dhu-portrait.ini`，主屏 720×1280，
  Surface 700×1190）与默认横屏 800×480 各一轮。真车存在竖向车机屏与窄窗口分屏态。
  **resolution 只能取 DHU 内置白名单**：800x480/1280x720/1920x1080/2560x1440/3840x1260
  （横）+ 720x1280/1080x1920/1440x2560/2160x3840（竖）；不支持的值（如 480x800）**静默
  回退 800x480**（控制台仅一行 "Resolution %s is not supported"，易漏看）。
  竖屏冒烟判据 = logcat `CarMapDisplay: onSurfaceAvailable 700x1190`。
  **尺寸热换重排已修（2026-12-11 二次定稿）**：`onSurfaceResized` 布局尺寸改取权威值
  `CarMapControl.metrics`（attachSurface 在 VD resize 后、本方法前已写入新表面尺寸）；
  **勿读 `context.resources.displayMetrics`**——vd.resize() 后 Display 指标/Resources
  缓存异步更新，同步读拿旧值 → MapView 按旧值重排 = 地图残留旧尺寸（首次竖屏冒烟
  实录：700x1190 表面上 800x400 横带，MATCH_PARENT 的 Compose 叠加层随窗口正常
  自适应 = 诊断单证）。双向验证：横↔竖热切 + 冷路径竖屏，地图均满铺可用区。
  真车语义：屏幕尺寸相对固定，尺寸变化只随重连发生 = attachSurface 热换路径
  （vd.resize + setSurface + onSurfaceResized），冷路径 VD 按新尺寸直建本就正确。
  **竖屏第二、三轮修复（2026-12-11）**：③底部内缩改阈值策略（`BOTTOM_INSET_APPLY_MIN=48`
  ——横屏标称 12~24px 依旧忽略零回归；竖屏媒体卡 208px 真遮挡吃进，车速环/行程卡/
  按钮行等一切底锚元素整体上抬避开；实机日志 `insets … B208 content 700x982` 确认）；
  ④`aheadPx` 改**可见区高**基准（`CarUiGeometry.aheadPx` 单源，车恒在当前显示面积
  70%——旧表面高混用竖屏遮挡下把锚点沉进媒体卡后面；横屏两值相等零回归）。
  单测：`portraitBottomOcclusionLiftsBottomAnchors` + `carAnchorHolds70PercentOfVisibleArea`。
  **遗留观察（宿主行为，非 app 缺陷）**：①竖屏下宿主把媒体卡放**底部**（横屏在
  右侧）——竖屏版分屏态（即③的遮挡源，已按真遮挡处理）；②宿主首页分屏态
  mapActionStrip 不渲染（横竖同）；③箭头/车速环的导航态视觉终验待模拟器健康或
  真车（几何级已被单测+实机 metrics 日志覆盖）。竖屏专项风险面：车速环
  `speedBadgeFits` 极窄守卫、卡片/面板宽随 contentWidth 自适应、`safeMapScale`。
  几何断言跑 `CarUiGeometryTest`（metrics 参数化构造竖屏实例）。
- 命令表：`dpad up/down/left/right/ur/ul/dr/dl/click/back/soft left/soft right/0-9/*/#/+`、
  `dpad rotate left/right`、`dpad flick left/right`；`keycode home/back/call/endcall/
  search/media*/navigation/tel`；`focus audio/nav/video`；`speed/accel/compass/gyro/
  location/odometer`；`day/night/daynight`；`restrict none/all`；`mic begin/play/
  repeat/reject`；`screenshot <file>`；`tap x y`；`touch`；`sleep`；`quit/exit/help/licenses`。
- **`screenshot <file>`** 直接输出 800x480 PNG（配合 PNG 探针可自主验证车机 UI）。
- **stdout 块缓冲**：重定向到文件看不到回显 → `script -qfc "..." /dev/null < fifo > log`
  伪终端包装（行缓冲 + `[E]:` 可见）。
- 投影输入楔死（所有 tap/dpad 静默但 TLS/VD 活着）→ 重建整链；规则：back 只在已知 pushed
  屏点一次，点后等 ≥8s。**诱因实证**：AA `:projection` 进程被 ANR 杀重启（负载尖峰期
  `TemplateNavigationService` START 超时）后 DHU 不重连就输入全哑；force-stop AA → 重拉
  server → 重启 DHU 即恢复。`pkill -f` 清旧进程时**勿与启动命令写在同一条 shell**（命令行含
  目标字符串会杀掉自己），用 `^script -qfc`/`^sh -c` 锚定或 `pkill -x`。
- **仪表板模拟**：`DHU_CLUSTER=1 scripts/dhu-connect.sh`（= `-c scripts/dhu-cluster.ini`，
  `instrumentcluster = true`）→ 多出 "Instrument cluster" 窗口（600x600，与主窗部分重叠：
  主窗用控制台 `screenshot`，仪表窗用 `xwininfo -root -tree` 取 id + `xwd -id` 抓）。DHU
  2.0 二进制含 `InstrumentClusterCallbacks`（nextTurn/nextTurnDistance/state），窗口为
  **纯文本调试风格**：`maneuver: <TYPE>(-1 -1)` / `step road name:` / `cue:` / `time to
  step:` / `eta:` + 手机状态两行；不渲染距离、车道图形、图标；CJK 字体缺字（「辅」「东」「线」
  显 tofu，非 app 问题）。富仪表板屏（app 自绘）= `DHU_CLUSTER_DISPLAY=1 DHU_BIN=<2.1 路径>
  scripts/dhu-connect.sh`（追加 `-c dhu-cluster-display.ini`，需 DHU 2.1+，见「仪表板屏自绘」）。
- AA 虚拟显示存在时 `uiautomator dump` 报 `null root node` → 手机侧定位用
  `adb exec-out screencap -p` + 识图判读（vision subagent / 兜底
  `scripts/dhu-shot-inspect.py`）。负载 >15 时 system_server ANR 弹窗**双层叠加**
  （"Process system isn't responding"），此时输入也不分发，等负载回落再点 Wait(540,1297)。
- AA17 车机屏 y400-480 = 宿主底部 dock（非应用区）；应用 Surface = y0-400（VD 800x400）。
- 地图右下缩放胶囊/定位钮/指南针/比例尺 = **高德 MapView 自带控件**（非 AA）：`uiSettings`
  里 `isZoomControlsEnabled/isMyLocationButtonEnabled/isCompassEnabled/isScaleControlsEnabled
  = false` 关闭；高德 logo 保留（合规）。

### 排查工具链

- 线路抓包：python TCP 代理夹在 adb forward 与 DHU 之间（5277→5278）hex 落盘。
- **模拟导航速度/暂停旋钮**（仅 EMULATOR 模式，导航中每秒轮询、改值即时生效）：
  `adb shell settings put global amapilot_emu_speed <km/h>`（删除设置 = 恢复默认 60）
  与 `amapilot_emu_pause 1|0`（`pauseNavi/resumeNavi` 真正停车；注意
  `setEmulatorNaviSpeed(0)` 引擎下限仍 ~9km/h）。**路口转角观察流程**：低速逼近 →
  距机动 ~30m 暂停 → 手机 TBT 切正北（右下 FAB，坐标用 uiautomator 取，随卡片高度
  变化）→ 双指放大（模拟器主屏触摸设备 `/dev/input/event2`，协议 B，事件须带
  PRESSURE/TOUCH_MAJOR 否则不生效）→ 截图做逐行中心线追踪。低速跟随态 zoom 19 会把
  车甩出屏（已知问题 12），俯视才拍得到转角。
- DHU gdb：二进制带完整符号。`catch syscall exit_group` + `SdlApp::galError`/`SDL_PushEvent`
  断点定位退出路径。
- ANR 区分：宿主 `CarApp.H.Tem` 报 `ANR_API: BIND` = app 冷启动没赶上 5s 时限（先启动
  MainActivity 预热进程再点车机图标）。

## 车机搜索与导航发起

- **搜索 = 宿主 SearchTemplate**（`CarSearchScreen`）：宿主渲染搜索栏+车机键盘+
  结果列表；查询走 SearchCallback 防抖的 AMap PoiSearch；手机 `CarSearchRelay` 退化
  为辅助通道（结果同步进搜索屏）。**宿主契约三约束**：headerAction 仅标准动作
  （`Action.BACK`）；`setLoading(true)` 与 `setItemList` 互斥；`onGetTemplate` 不得外抛
  （违者崩溃 + 宿主错误屏）。
- **车机端发起导航必须经 `CarRouteStarter`**：以新鲜会话位置为起点（优先使用仍和巡航
  实时定位一致的显示位），车机/系统 GPS 兜底统一转 GCJ-02。精确定位暂不可用时，
  算路可采用 60 秒内绘制的车标；无近期车标时，使用 60 秒内、精度 ≤100m 的系统定位
  （例如停车时的网络定位）。这两个备用起点不改变导航定位。
  无合格起点时短暂请求位置，不使用无时效限制的缓存。用 `independentCalculateRoute` 先算路，等待期间旧会话继续提供
  定位；无有效路线时不启动。确认时若起点已移动超过 100m，按新车位重算。诊断日志
  `route origin` / `route plan completed` 记录来源和耗时。
- **预导航选路**：算路期间 pill「算路中…」；多路线 push 选路屏并保留独立路线组，二次
  确认后才停旧会话，以 `startNaviWithPath` 启用所选路线；单路线直接应用。用所选路线的
  距离与时间初始化行程卡，随后由引擎引导更新。
- **选路栈语义**：push 后预导航栈 = Navigation→Search→RouteSelect（back = 回地点选择页）；
  导航中 = Navigation→RouteSelect（back = 回地图）。提交 = `exitRouteSelect` + pop；
  back 退出 = 屏 lifecycle onDestroy 收选路图形态。
- **宿主 ✕ / 终止导航 = `onStopNavigation`**：app 先 `navigationStarted()`，否则库内闸门
  不放行；停止时对称 `navigationEnded()`（ticker 收集 `NaviSession.isActive` 同步）。
- **手机辅助态 = 会话级**（`CarMapControl.carConnected`：onCreateScreen 置位 / ON_STOP 复位 /
  ON_START 恢复 / ON_DESTROY 双保险）。宿主 push 搜索屏会回收地图 Surface；**车机断开 ≠
  会话销毁**（只派 ON_PAUSE/ON_STOP 并保留会话等重连，挂 destroy 链 = 真车断开后卡死）。
- **idle 模板必须是 NavigationTemplate**（宿主按首个模板判定是否派发 Surface；idle 用
  ListTemplate = 概率性不派发）。
- **宿主派发空 Surface（宽高 0/ null）后不再重派**：`onSurfaceAvailable` null 时**不可**
  置 `surfaceReceived=true`（会停掉 10s 重注册）→ 保持 false 逼宿主销毁重建（防僵尸黑屏）。
- **Presentation 离屏只 onPause 不 onDestroy**（共享 MapView 单例，dismiss 时 destroy
  会让下一个 Presentation 拿死引擎 = 黑屏）；新 Presentation 须同步 rendering 暂停态。

## 仪表盘/HUD 行程推送（updateTrip）

- **通道 = `NavigationManager.updateTrip(Trip)`**（`auto/TripPusher.kt`，**进程级单例**，自带
  250ms 节拍；主屏 `NavigationScreen` init 挂载/销毁摘除）。官方契约：数据"可渲染在仪表板
  屏幕/平视显示器/悬浮导航条"，**车端是否显示取决于车辆能力**（可能什么都不显示，宿主静默
  接收，app 无感）。车道**结构化 + 位图同发**（与 Google Maps 同策略）：`Step.addLane(Lane)`
  是仪表盘/HUD 的**主要**消费形态（javadoc 原话），`setLanesImage` 位图是富显示优先形态；
  硬约束"设图必须配 addLane"（`Step.build` 抛）天然满足。位图 = `ui/components/LaneBarBitmap.kt`
  `renderLaneBarBitmap`：判定/配色/字形与主屏 `LaneRow` 像素级同源（`laneCellKind` /
  `resolvedParts` 抽成共用纯函数；Compose ImageVector 脱离组合树不可渲染，用 Android Canvas
  重画，含 `PathNode → android.graphics.Path` 迷你转换），500×74dp 建议框、固定 2x 渲染、
  透明底，debug 包落盘 `cacheDir/lanes-image.png` 供 adb 取证。
- **仅 `navigationStarted…navigationEnded` 之间有效**（否则宿主丢弃；客户端按 manager 实例
  记账，失败不记账 + 2s 退避）；途中重算发
  `Trip.Builder.setLoading(true)`——**加载态下挂 step 抛 IllegalArgumentException**。源 =
  `NaviSession.recalculating`：`recalculate()`（导航进行中）+ 引擎
  `onReCalculateRouteForYaw/ForTrafficJam` 置位，算路回调（IntArray 与 `AMapCalcRouteResult`
  两套重载都收）清零，20s 超时兜底（Handler 懒取：单例初始化勿触 Looper，纯 JVM 单测会加载）。
- **节流 = 内容变化才推**（机动/道路/车道结构化内容含高亮/昼夜/取整距离·时间档：>10km
  按公里、>1km 百米、>200m 50m、以下 10m）。模拟导航车速快 ≈ 1 次/秒，真车 60km/h ≈ 3s 一次。
  车道位图只在键变化时重渲染。
- **AMap → AA 映射**（`navigation/ManeuverTypes.kt`）：`carManeuverType` IconType →
  `Maneuver.TYPE_*`（未知类型部分车整条跳过，NONE/DEFAULT/步行类返回 null 走 cue 兜底）；
  环岛用 `ROUNDABOUT_ENTER/EXIT_CCW`——**`ENTER_AND_EXIT_*` 强制出口序号**（缺省抛），
  AMap 无出口数（`AMapExitDirectionInfo` 只有高速出口名）。`carLanesOf` = `laneDirsOf` +
  `resolveLaneHighlight` 同源（车道条/结构化车道高亮语义永远一致），公交/潮汐/可变/空位以
  `SHAPE_UNKNOWN` 占位保车道数。`carManeuverCue` = cue 兜底：手机卡片对 MERGE 等机动刻意
  只出图标不出文字，但仪表盘/HUD 没有我们的图标（实证：DHU 仪表窗 `cue:` 行仅兜底后出现）。
- 终点名 `NaviSession.destinationName` 经 `CarRouteStarter.start(…, name)` /
  `openPreNavSelect(…, destName)` / `TbtScreen(destinationName)` / MapScreen
  `onStartNavigation` 第 4 参透传；DHU 不显示 Destination，部分真车显示。
- **验证路径**：车机搜索首页历史行 → 多路线 push 选路屏 → 点推荐行 `commitPreNav`；或手机
  `am start -a VIEW -d "androidamap://poi?sourceApplication=x&p=ID,lat,lng,name"` →
  ShareReceiveActivity「设为目的地」(540,1168)——车机已连接时多路线会 push 选路屏等车机
  点击，**近距离单路线直接 start**。手机 UI 在车机连接态被 `CarConnectedScreen` 挡住，搜索页
  不可用。到达后的 `navigationEnded` 在模拟器验不到（已知问题 #11 卡 3m），用宿主行程卡 ✕
  (62,344) 走 `onStopNavigation` 验证。DHU 仪表窗实测：`MERGE_RIGHT` / 路名 / `cue:` /
  `time to step` / `eta` 与主屏行程卡同源一致。
- **DHU "Instrument cluster" 窗口永远不显示车道**：它是文本调试面板，二进制里全部格式串只有
  `maneuver: %s(%d %d)` / `cue: %s` / `step road name: %s`（+ time/eta/手机状态），没有任何
  lane 字段——收到车道数据也不画，换 Google Maps 一样。车道确实在发：DHU 二进制含
  `gal.NavigationLane(.LaneDirection)` 等 GAL 协议消息（手机→车机侧），日志 `lanes=N +img`
  可证；本地能"看到"车道的只有主屏车道条与落盘的 `lanes-image.png`。HUD 是否画路口车道
  方向只有真车能答（判据：同车 Google Maps 的 HUD 有没有车道箭头）。

## 仪表板屏自绘（Cluster Display API）

- **是什么**：全液晶仪表盘（TFT 屏）的第二块显示屏，宿主单独 bind 会话 + 单独派发 Surface，
  我们自绘地图。与 HUD 无关（HUD 只吃 updateTrip 元数据）；车没有仪表屏时宿主根本不建会话。
- **声明与分流**：manifest CarAppService intent-filter 加 `androidx.car.app.category.FEATURE_CLUSTER`；
  `NavigationCarAppService.onCreateSession(SessionInfo)` 按 `displayType == DISPLAY_TYPE_CLUSTER`
  分流到 `ClusterNavigationSession`（主屏 → `NavigationSession`）。两套会话各有独立 CarContext/
  ScreenManager/binder。
- **仪表会话 = 纯渲染会话，不得触碰导航所有权**：不调 `navigationStarted/Ended`、不注册
  `NavigationManagerCallback`、不挂 TripPusher。**实证（AA 17.9 + DHU 2.1）**：仪表会话镜像
  调用 `navigationStarted()` 后，宿主在两会话都 started 的 ~1.3s 后向仪表会话下发
  `onStopNavigation`，导航被停（单击/无输入均复现）；去掉镜像后导航稳定跑 6 分钟+。导航所有权
  与推送只由主屏会话持有（官方"标准协议"：app 调一次 navigationStarted，仪表屏跟随）。
- **模板**：仪表板屏仅支持 NavigationTemplate 且无输入；NavigationTemplate 强制非空
  ActionStrip → 挂标准非交互 `Action.APP_ICON` 占位。不挂 RoutingInfo/行程卡（质量规范 NF-9：
  仪表板屏仅地图瓦片 + 路线；Play 审核项，勿为"仪表上看车道"破例）。
- **渲染**（`ClusterMapDisplay`）：复用主屏的 VD + Presentation 通道挂**第二块** MapView（主屏
  Presentation 本就是独立 MapView，进程内三块 MapView：手机 MapHolder / 车机 / 仪表）。只画
  地图 + 路线主线 + 终点图钉 + 车箭头，2Hz 跟随（`AutoZoom` 同源再整体回退 1.5 级 =
  更宽上下文；**俯仰恒 0 正上 2D 跟随**——2026-12 定稿：箭头 billboard 无贴地透视
  诉求，小屏一瞥 2D 上下文最实用，沿革 55°→70° 拉齐→正上；取景中心
  `setPointToCenter(0.5w, 0.62h)`），已走路线用灰线覆盖（与主屏同投影和棘轮），无路况/选路层/Compose 叠加层。
  **视觉密度自适应缩放 `clusterViewScale`**（2026-11）：宿主给 app 的可用区常是仪表板面板
  子区域（小到 400px），引擎底图字号只随 VD density 渲染 → 小画布上 POI 字占宽 ~9.5%
  （主屏 0.6 缩放后 ~3%）＝观感「字太大」。走主屏 MAP_VIEW_SCALE 同构补偿：1/scale 布局
  + pivot(0,0) scale，**线宽/箭头/pin 位图 ×1/scale、锚点 px ÷scale**（箭头/路线屏上
  尺寸不变，仅底图内容相对缩小）；宽度锚定 ≤800px 线性（下限 0.5）、≥800 不干预、
  2048 GL 帽同 `safeMapScale`。注意：`setPointToCenter` 收 MapView 像素（GL 表面 =
  屏 ÷scale，恒除后传）。
  车箭头用 **billboard**（`setFlat(false)`，屏幕角 = 航向 − cameraBearing）：贴地 flat marker
  在导航态（加路线 polyline 后）不出帧（DHU 2.1 实证，ASCII 像素图核对），billboard 空闲态/
  导航态均可见。渲染暂停规则同主屏
  （`CarMapControl.pauseCarRendering` 同时暂停两块）。Surface 热换走 `VD.setSurface`，离屏
  绝不 onDestroy。诊断：`ClusterMapDisplay: follow:` 每 5s 一条（车位源/相机/箭头状态）。
- **DHU 2.1 验证**：`sdkmanager --sdk_root=<独立目录> --channel=1 "extras;google;auto"`（2.0
  没有 `displaytype`；独立 SDK 目录，本机安装路径见 `AGENTS.local.md`）；启动追加 `-c scripts/dhu-cluster-display.ini`
  （= 样例 `config/cluster.ini` 的 `[display:cluster]`，可与 `instrumentcluster` 元数据窗同开）
  → 三个窗口：主屏 800×480、`[cluster]` 仪表板屏 400×400（样例 Margin 裁切所致；左下角黑块 +
  宿主 ✕ 是宿主件）、元数据仪表窗 600×600。`[cluster]` 窗用 `xwininfo -root -tree` 取 id +
  `xwd -id` 抓（主窗用控制台 `screenshot`）。实测：两屏瓦片都慢（模拟器 EGL ~500ms/帧，
  等 1–2 分钟），导航态地图 + 路线 + billboard 车箭头正常（ASCII 像素图核对）；宿主首页为
  **分屏态**（app 在左半 x<476，右半媒体卡），点 (755,45) 会落在媒体卡上。
- **模拟器负载**：两块 MapView + AA 编码两路视频 → 客户机 loadavg 15~55、`pm install` 可能
  `Broken pipe`、system_server ANR 弹窗双层叠加甚至被压死重启（DeadSystem，所有 app 被杀）。
  对策：仪表屏 MapView **不**走模拟器的连续渲染对策（相机 2Hz 在动，按需重绘足够）；手机
  预启动后按 HOME 让手机地图暂停；一切操作等负载回落再做。

## 车机地图自绘（VirtualDisplay 方案）

车机屏用高德自绘替代宿主 Google 地图（`auto/CarMapDisplay.kt` + `auto/CarMapUi.kt`，
设计规范 `docs/CAR_UI_DESIGN.md`）：

```
宿主 SurfaceContainer.surface
  └─ createVirtualDisplay(该 Surface)          // 合成目标 = 车机屏
       └─ CarMapPresentation (Presentation)     // 外部显示官方通道，无需权限
            ├─ MapView (GLSurfaceView)          // 高德夜间样式
            └─ ComposeView 叠加层                // 转向卡 + 信息卡 + 操作行
```

- **持久化地图**：VD/Presentation/引擎为 companion 级单例，Surface 热换用
  `VirtualDisplay.setSurface`（毫秒级）；`stop()` = detach 不销毁，`destroy()` 仅进程级。
- **回调在 binder/主线程**：`onSurfaceAvailable/Destroyed` 内只做毫秒级投递，重活甩后台+
  延迟（**分级**，见 `CarBootPace`），否则宿主 5s 回调超时 → 收回 Surface。
- **启动白屏/黑屏 ≠ 瓦片重新下载**：高德 3D 引擎自带磁盘瓦片缓存（同区域重复打开不
  重拉；v11 3D jar 内含 `com.amap.api.maps.offlinemap.OfflineMapManager` 离线城市包
  API，属弱网增强、与启动空白无关）。空白 = ①引擎 native 初始化 + GL 首帧（手机冷
  启动 2~4s）；②车机冷会话的防 ANR 错峰延迟（原 8s+3s+1.5~2s ≈ 13s，模拟器/DHU
  定档）。**修复（2026-11 定稿）**：`CarBootPace` 启动分级——模拟器保持长档
  （8s/3s/1.5s），真机短档（1.2s/0.4s/0.5s），`Settings.Global amapilot_car_boot_pace`
  （1=快 2=慢，缺省按设备）可实车调；手机端 `MainActivity.onCreate` posted 引擎预热
  （隐私已同意+key 有效+崩溃自救通过三守卫；`Settings.Global amapilot_prewarm=0`
  可关闭——2026-12 诊断开关，当日「无窗口预热 → 引擎半死」嫌疑已被扇形冻结误读
  解释、真车 prewarm 开位置流正常，开关保留为排查工具）+ windowBackground 对齐主题底色
  （`window_background_day/night`）+ `MapHolder.mapReady`（onMapLoaded 单次置位，
  `reset` 重挂防 `clear()` 清监听）驱动 `MapScreen` 加载占位（8s 兜底淡出）。
- **`setSurfaceCallback` 重注册会让宿主销毁重建 Surface** → 只在"尚未拿到 Surface"时按
  10s 间隔重试，拿到后停手。
- **模板态门槛**：只有 NavigationTemplate 才派发 Surface → 巡航必须已激活（GPS 有定位）。
- 转译模拟器引擎初始化 4~6s 可能超 5s 时限（首会话触发一轮 ANR 后已载入，真机 <1s）。
- **放弃的路线**：TextureView + SurfaceTexture + GL blit（attach/detach 被框架拒绝）；
  Activity + `setLaunchDisplayId`（需 `INTERNAL_SYSTEM_WINDOW` 签名权限）。

## 参考文档

- `docs/CAR_UI_DESIGN.md` — 车机 UI 规格（布局/坐标/路线渲染/相机/车道）
- `docs/SIM_ENV_SETUP.md` — 模拟器 + DHU 环境搭建与迁移清单
- `docs/PLAY_UPLOAD_GUIDE.md` — Play 内部测试轨道上传手册
- `docs/OPEN_SOURCE_COMPLIANCE.md` — 开源合规盘点（历史 GPL 分析 + Apache-2.0 换证决策）

外部：[高德 Android SDK](https://lbs.amap.com/api/android-sdk/overview) ·
[Android Auto](https://developer.android.com/training/cars/apps)
