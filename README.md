# MapLab

MapLab 是一个基于 OpenStreetMap（OSM）的地图算法工作台。你可以用 GPS 轨迹检查地图匹配结果，在同一路网上比较不同寻路算法，也可以沿轨迹或规划路线模拟驾驶。

[第一次运行](#第一次运行) · [地图匹配](#地图匹配) · [路线规划](#路线规划) · [三维驾驶](#三维驾驶) · [技术栈与代码入口](#技术栈与代码入口) · [操作与 API 手册](docs/road-track.md)

**初次使用**　新库的业务表为空。要复现下图，请先导入[上海黄浦 240 点模拟轨迹](db/examples/insert_track.sql)，再下载附近的 OSM 路网。页面里的「下载示例」只有 5 个点，供试用 TXT 导入格式。

## 地图匹配

[![第 33 个轨迹点的候选路段与相对得分](docs/images/lab-match.png)](docs/images/lab-match.png)

**候选道路**　回放到第 33 点，橙点表示 GPS 位置，蓝色虚线圈表示搜索范围。三条候选路段的得分接近，算法选中了绿色的金陵中路。右侧百分比表示候选之间的相对得分，匹配准确率需要用人工标注评估。

[![在淮海中路预览第 60 至 82 点的区间标注](docs/images/lab-range.png)](docs/images/lab-range.png)

**区间标注**　图中第 60 至 82 点经过同一段淮海中路。拖动滑块选好区间，再点选地图上的路段。右侧预览预计新增 23 个标注，保存时会跳过已有标注的点。

## 路线规划

[![双向 A* 与 Yen 算法生成的三条驾车路线](docs/images/lab-route.png)](docs/images/lab-route.png)

**路线对比**　蓝线是当前选中的 580 米路线，另外两条备选路线分别为 587 米和 678 米。点击右侧方案可切换高亮路线，查看里程和途经路段。

1. 下载覆盖起终点及周边的「道路与属性」和「道路规则 · 转向限制」。规划路线无需 GPS 轨迹。
2. 切换到「路线规划」，在地图上依次设置起点和终点。选择 Dijkstra 或 A*，两者均支持双向搜索。
3. 将方案上限设为 1 至 3 条。需要备选时，可选「重复路段惩罚」或「Yen · 无环备选」。点击「开始规划」，实际返回的方案可能少于上限。

比较算法时，保持起终点和路网一致，将方案上限设为 1 条。搜索耗时不含数据库查询、建图和网络传输。规划仅考虑已下载的路网和部分通行规则，结果仅供调试，不用于实际导航。[查看算法与限制](docs/road-track.md#路线规划)

## 三维驾驶

载入 GPS 轨迹或选好规划路线后，切换到「三维驾驶」。在左上角选择路径来源，点击「开始模拟」。播放中可以切换视角和车速，拖动进度条会暂停在指定位置。

[![跟车视角下车辆沿蓝色 GPS 轨迹转弯](docs/images/lab-drive-follow.png)](docs/images/lab-drive-follow.png)

**跟车**　镜头随车辆转向。三张图展示同一路口附近的不同视角，蓝线是模拟 GPS 轨迹，灰色道路来自 OSM。截图区域未导入建筑轮廓，楼房由程序模拟生成。

| 俯视 | 自由视角 |
| --- | --- |
| [![俯视路口，对照轨迹和路网](docs/images/lab-drive-top.png)](docs/images/lab-drive-top.png) | [![从侧上方查看转弯处和周边街区](docs/images/lab-drive-free.png)](docs/images/lab-drive-free.png) |
| 从上方对照转弯前后的轨迹与道路位置。 | 拖动方向盘或画面调整角度，使用滚轮或加减按钮缩放。 |

## 第一次运行

以下命令在 macOS 上验证过，请用普通用户在仓库根目录执行。独立实例的启动脚本依赖 Unix 用户身份和本地套接字，尚未验证 Windows。建议把仓库放在较短的路径下，以免 PostgreSQL 套接字路径过长。

### 1. 检查环境

| 工具 | 要求 | 用途 |
| --- | --- | --- |
| JDK、Maven | Java 17、Maven 3.9 | 编译和运行 Spring Boot |
| Node.js、npm | 建议 Node.js 22.12 以上 | 构建 Vue 3 和 OpenLayers |
| PostgreSQL、PostGIS | PostgreSQL 18 和匹配该版本的 PostGIS | 道路空间查询、增量导入和轨迹存储 |
| Python | Python 3.10 以上，使用标准库 | 管理本机实例和导入样本 |

```sh
export JAVA_HOME=$(/usr/libexec/java_home -v 17)
mvn -v
node -v
npm -v
python3 --version
pg_config --version
ls "$(pg_config --sharedir)/extension/postgis.control"
```

确认 Maven 使用 Java 17，且 `pg_config` 指向 PostgreSQL 18。路网入库通过 `RETURNING OLD/NEW` 区分新增和更新。若最后一条命令找不到文件，先检查 PostGIS 是否与该 PostgreSQL 安装匹配。

### 2. 构建并启动

首次构建需要从 npm 和 Maven 仓库获取依赖。先构建前端，后端打包时会将 `frontend/dist` 一并放入 JAR。

```sh
(cd frontend && npm ci && npm run build)
(cd backend && mvn package)
```

若已安装前端依赖并缓存全部 Maven 依赖，可用下面两条命令替代上述构建步骤。

```sh
(cd frontend && npm run build)
(cd backend && mvn -o -s offline-settings.xml -gs offline-settings.xml package)
```

**选择一种启动方式。** 两种方式默认使用同名数据库 `maplab`，但连接不同的 PostgreSQL 实例，数据彼此独立。

| 启动方式 | 页面地址 | PostgreSQL 默认端口 | 应用账号 | 初始化 |
| --- | --- | --- | --- | --- |
| A. 项目独立实例 | [打开 MapLab](http://127.0.0.1:5174/) | 55440 | `civic_app` | 首次启动自动建库建表 |
| B. 已有 PostgreSQL 服务 | [打开 MapLab](http://127.0.0.1:8080/) | 5432 | `mm_workbench_app` | 需预先建表和授权 |

**A. 首次体验**　运行 `python3 scripts/workbench.py start`。脚本在 `.local/workbench/` 管理独立数据库并启动后端。停止时执行 `python3 scripts/workbench.py stop`，数据会保留。

**B. 使用已有 PostgreSQL 服务**　按[数据库初始化顺序](#数据库初始化顺序)准备项目库。创建应用账号并授权，权限可参考 [provision 函数](scripts/workbench.py)。确认连接配置后运行 `sh scripts/start-system.sh`。默认连接 `127.0.0.1:5432/maplab`，可用 `GIS_DB_URL`、`GIS_DB_USER`、`GIS_DB_PASSWORD` 覆盖。脚本首次运行生成底图加密文件 `.runtime/basemap-key`，请单独备份。按 Ctrl+C 仅停止后端。

**已有数据的项目**　建库脚本只用于新安装，不会给已有数据库改名。方式 B 可在 `.runtime/database-name` 里单独写一行原库名。显式设置的 `GIS_DB_URL` 优先。DataGrip 也应连接原库。方式 A 检测到旧实例及其原有加密文件时沿用原库名。

### 3. 在路口做一次对照实验

可选的[示例 SQL](db/examples/insert_track.sql) 插入一条 240 点合成轨迹，重复执行不会新增副本。根据上一步的启动方式选择导入方法。

- **方式 A**　在仓库根目录执行 `python3 scripts/workbench.py example`，此命令只写入项目独立实例。
- **方式 B**　在 DataGrip 或 psql 中以项目库所有者身份连接目标数据库，执行上述 SQL。受限应用账号通常没有写入模拟标识列的权限。

1. 刷新页面，选择「上海黄浦 · 路口转弯（模拟 · 240 点）」。先缩小地图，让路口周围约 1 公里的街区可见。点击「图层」右侧的下载图标，用当前视口或框选范围下载 OSM 路网。等待入库完成，定位轨迹，将进度拖到第 **33 / 240** 点。没有路网时可以回放，但没有匹配候选。
2. 搜索半径设为 60 米，连续点数设为 1，点击「应用并重算」。观察距离最近的道路。
3. 保持其他参数不变，将连续点数改成 4，再次重算。历史路网快照中，选中道路会从龙门路变为金陵中路。更新路网或调整其他参数后结果可能不同。
4. 点击「重新开始」回到起点，再点击「播放」观察转弯。橙点表示原始位置，蓝色虚线圈表示搜索半径，绿色道路为选中结果，红色道路为其他候选。点击道路可查看属性，轨迹重叠时按住 Shift 点击。

面板百分比表示当前候选之间的相对得分，不能用作真实准确率。[算法与调参指南](docs/map-matching.md) 给出了第 33 点的计算过程。

### 4. 导入自己的轨迹

准备 UTF-8 TXT 文件，坐标使用 WGS84，经度在前。以下两行可直接保存为文件。

```text
121.4750000,31.2300000,2026-12-20T02:00:00Z
121.4750300,31.2300100,2026-12-20T02:00:01Z
```

点击「导入轨迹文件」，选择自己的 TXT 或下载的格式示例。每条轨迹最多 20,000 个有效点，导入后可在轨迹列表中重新选择。

**下载与显示地图数据**　点击「图层」右侧的下载图标，选择当前视口或框选范围。按点、线、面勾选类别，默认只下载道路。确认后，工作台将选区和类别发送给 Overpass，并把返回的数据分类入库。

在「图层」菜单中控制显示，点击子项右侧的彩色图标调整样式。点击地图要素查看属性，多个要素重叠时可在详情框中切换。[查看下载说明](docs/road-track.md#下载地图数据) · [配置可选底图](docs/road-track.md#底图密钥管理)

### 5. 给轨迹点标注参考道路

1. 暂停回放，点击底栏「人工标注」。每个点只能确认一条路段。选中另一条会替换当前选择，再点已选路段可取消。证据不足时选「无法判断」，道路未收录时选「路网缺失」。
2. 单点标注点击「保存并下一点」。连续多个点经过同一路段时，用「区间标注」选择起止点和路段，保存前核对新增与跳过数量。
3. 退出标注后点击「评估匹配准确率」。算法按原始轨迹取历史窗口，标注点可以不连续。只有已确认单条路段且几何未变的点计入分母。匹配到其他路段或未匹配都计错。

准确率仅反映有效标注样本。点击地图上的红叉或棕色问号可检查错配和未匹配点。[标注与评估接口](docs/road-track.md#人工标注)

## 技术栈与代码入口

| 层次 | 技术与职责 | 入口 |
| --- | --- | --- |
| 地图与回放 | Vue 3、Vite、OpenLayers。处理视口、图层、投影与回放 | [地图组件](frontend/src/components/CivicMap.vue) · [回放控制](frontend/src/composables/usePlayback.js) |
| 三维驾驶 | Three.js 渲染车辆、路线与建筑，按里程插值模拟行驶 | [驾驶面板](frontend/src/views/DriveView.vue) · [三维场景](frontend/src/map/driveScene.js) · [路径插值](frontend/src/map/drivePath.js) |
| 接口与业务 | Spring Boot 4、Spring MVC。校验请求，截取最近连续点 | [控制器](backend/src/main/java/org/civicgis/controller) · [匹配服务](backend/src/main/java/org/civicgis/service/impl/RoadMatchServiceImpl.java) |
| 地图匹配 | Java 17、滑动窗口 HMM、Viterbi。综合投影距离和路网连通性选路 | [RoadMatcher](backend/src/main/java/org/civicgis/domain/RoadMatcher.java) |
| 路线规划 | 有向路网、单向与双向搜索、备选路线生成 | [RoutePlanner](backend/src/main/java/org/civicgis/domain/RoutePlanner.java) · [规划服务](backend/src/main/java/org/civicgis/service/impl/RouteServiceImpl.java) |
| 持久化 | MyBatis XML、PostgreSQL、PostGIS。按视口查路，使用 GiST 空间索引和 JSONB | [Mapper SQL](backend/src/main/resources/mapper) · [数据库脚本](db) |

[架构导读](docs/architecture.md) 串起一次单步回放的调用过程。[操作与 API 手册](docs/road-track.md) 说明 TXT 格式、历史分页、下载限制和可选底图。

### 数据库初始化顺序

[启动脚本](scripts/workbench.py) 会检查已有表，按需执行下列脚本。编号表示新库初始化顺序，已有库无需重建。建表脚本不能直接在已有表上重复执行。

| 脚本 | 用途 |
| --- | --- |
| [000](db/000_create_database.sql) | 在维护库中创建工作台数据库，仅首次建库时执行 |
| [001](db/001_road_network.sql) | 启用 PostGIS，创建道路表和空间索引 |
| [002](db/002_road_tags.sql) | 增加 OSM 原始标签列 |
| [003](db/003_gps_track.sql) | 创建轨迹表，按顺序保存采样点 |
| [004](db/004_simulated_tracks.sql) | 增加模拟轨迹唯一标识，供可选示例去重 |
| [005](db/005_basemap_key.sql) | 创建底图密钥密文表 |
| [006](db/006_point_annotations.sql) | 保存人工标注及其与具体道路的关联和几何快照 |
| [007](db/007_map_features.sql) | 交通设施、驾车服务和转向限制的分类点位、原始标签和空间索引 |
| [008](db/008_feature_geometry.sql) | 保留原有点位，扩展类别并支持线和单环面 |
| [009](db/009_esri_basemap.sql) | 为已有底图密钥表增加 Esri 支持 |

如需在已有 PostgreSQL 实例手动建库，使用有建库权限的账号在 DataGrip 连接维护库 `postgres`，开启自动提交，单独执行 [000](db/000_create_database.sql)。已有同名库时跳过此步。随后切换到 `maplab`，使用 psql 按顺序执行 001–009，这些文件含 psql 专用命令。手动建库不会创建应用账号或配置权限。方式 A 由脚本管理独立实例，无需手动执行这些 SQL。

## 日常开发

- **前端热更新**　保持后端运行，执行 `(cd frontend && npm run dev)`，打开 [开发页面](http://127.0.0.1:5173/)。开发服务器将 `/api` 转发至本机 8080 端口。使用独立测试实例时，在 `frontend/.env.development.local` 设置 `DEV_API_TARGET=http://127.0.0.1:5174`。
- **环境配置**　[公共配置](frontend/.env) 设置默认经纬度和缩放级别，[开发配置](frontend/.env.development) 设置端口和代理。个人覆盖分别写到 `frontend/.env.local` 和 `frontend/.env.development.local`，修改后重新启动 Vite。打包版需重新构建。
- **更新服务**　按所选启动方式先停止后端，再构建并重新启动。重复执行 `start` 不会重新加载 JAR。
- **DataGrip 连接**　新安装的默认数据库为 `maplab`，业务 schema 为 `civic`。方式 B 使用已有服务的连接信息。仅方式 A 支持以下密码管理操作。要用 `civic_app` 连接 `127.0.0.1:55440`，在服务运行时执行 `python3 scripts/workbench.py datagrip`。此操作会设置本机登录密码并重启后端。如需自定义或更换密码，执行 `python3 scripts/workbench.py set-password`，按提示输入两次。仅支持英文字母、数字、下划线和短横线。密码保存在 Git 忽略的 `.local/workbench/datagrip-password.txt`，启动时通过 `GIS_DB_PASSWORD` 注入 Spring Boot。

### 运行测试

```sh
(cd frontend && npm test)
(cd backend && mvn test)
python3 scripts/workbench.py test
```

前两条分别运行前端测试和 Java 单元测试。第三条依赖已缓存的 Maven 依赖，在独立的 `civic_test` 库检查空间查询、路网更新、轨迹回滚和密钥存取。默认跳过联网 Overpass 用例。

在项目库执行以下查询，改变包围盒大小，对比索引使用、实际行数和缓冲区读取量。小样本可能出现顺序扫描。

```sql
EXPLAIN (ANALYZE, BUFFERS)
SELECT osm_way_id FROM civic.road_link
WHERE ST_Intersects(geom, ST_MakeEnvelope(121.47,31.22,121.475,31.225,4326))
ORDER BY osm_way_id LIMIT 401;
```

## 数据来源与使用边界

- 在线下载的路网来自 OpenStreetMap，© OpenStreetMap contributors，按 [ODbL 1.0](https://opendatacommons.org/licenses/odbl/1-0/) 提供。模拟轨迹沿上海 OSM 道路生成。仓库附带 5 点 TXT 格式示例和可选的 240 点模拟轨迹 SQL，不包含道路快照或真实行车轨迹。
- 项目仅用于本机调试，没有用户隔离。请使用脱敏轨迹，不对公网开放。不要提交 `.local/`、`.runtime/`、个人环境文件、真实轨迹或密钥。浏览器可读取所有 `VITE_` 配置。
- 未验证真实行车匹配准确率、高并发性能或生产部署。第三方地图的覆盖、授权、费用和坐标对齐需单独核实。
