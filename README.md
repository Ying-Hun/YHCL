# YHCL

YHCL 是一个使用 JavaFX 编写的 Minecraft 启动器，界面为深色玻璃（Dark Slate）风格，提供版本管理、资源下载、联机、Mod 管理等一站式功能。

当前版本：**v0.1.10beta**

- GitHub：<https://github.com/Ying-Hun/YHCL>
- Gitee：<https://gitee.com/Ying_Hun/YHCL>

## 功能特性

### 启动与版本管理
- 自动扫描本机 Java，按版本需求自动选择；旧版本（如 1.16.5 Forge）强制使用 Java 8，本机没有时自动下载并缓存
- 版本安装、复制、删除（删除先进回收目录）、备注
- 启动环境体检、一键修复游戏文件（全量 SHA1 校验，缺损自动补下）
- 游戏参数 / JVM 参数自定义，可选 G1GC、ZGC、Shenandoah

### 下载
- 版本、Mod、整合包、光影、材质包、数据包一站式下载
- BMCLAPI 镜像 / 官方源可切换，支持智能测速自动选最快源
- 大文件分片并发下载，线程数（1~256）与全量限速可调
- 下载过程可视化：悬浮球进度、下载详情页、失败自动重试
- 下载页 Forge「锤子打铁」加载动画（矢量关键帧，无外部图片）

### Mod 与实例
- Mod 管理：安装、启用/禁用、删除、更新检查（Modrinth 哈希比对）
- 模组体检：缺失依赖、重复 ID、加载器不匹配、无法识别的 jar
- 实例导出整合包：一键打包 `mods / config / options / saves` 等

### 联机
- Terracotta / FRP 联机，内置节点配置
- 「我的服务器」Motd / 在线人数 / 延迟实时查询

### 账户与个性化
- 离线登录、微软正版登录、第三方（Yggdrasil）登录
- 离线皮肤：Steve / Alex / 正版皮肤 / 自定义 PNG 导入，64×64 像素皮肤编辑器（平面 / 3D 预览）
- 自定义背景图（可调蒙版浓度、按比例适配窗口）、背景音乐（列表、音量、随机、循环、SMTC 系统媒体浮窗、游戏联动）
- 界面语言：中文 / English / 日本語
- 全局搜索 `Ctrl + K`：页面、功能、已安装版本、截图，以及设置项直达并高亮

### 其他
- 启动器自更新（Gitee 优先、GitHub 回退）
- 设置备份导出 / 导入（导入前自动留 `config.json.bak`）
- 托盘常驻：有下载任务时收进托盘，完成后自动关闭

## 运行要求

- Windows 10 / 11（x64）
- 发布版 `YHCL.exe` 为单文件自解压程序，内置运行环境，无需单独安装 Java
- 从源码构建需要 JDK 21 与 Maven

## 下载与使用

1. 从 Releases 下载最新的 `YHCL.exe`
2. 放到任意目录运行（首次启动会在同目录解压运行环境）
3. 在「设置 → 游戏目录」指定 `.minecraft` 位置，或在首页直接选择/安装版本

## 从源码构建

```bash
mvn -DskipTests package
```

产物位于 `target/`。打包单文件 exe 使用仓库内的 SFX 脚本（需 .NET Framework 的 `csc.exe`）：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File target\probe\build.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File target\probe\build-sfx.ps1
```

## 目录说明

- `src/main/java/com/deepslate/yhcl`：启动器源码
  - `MinecraftService`：版本解析、依赖下载、启动参数、Java 选择与下载
  - `App`：全部界面与交互
  - `ForgeSplash`：下载页打铁加载动画
- `src/main/resources`：样式（`darkslate.css`）、图标等资源
- `target/probe`：构建与 SFX 打包脚本

## 开源协议

本项目使用 [木兰宽松许可证，第 2 版（Mulan PSL v2）](LICENSE)。

## 免责声明

YHCL 为第三方启动器，与 Mojang Studios / Microsoft 无隶属关系。Minecraft 是 Mojang Studios 的商标。请通过官方渠道购买正版游戏。
