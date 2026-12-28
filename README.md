# PlayRetro NAS 版

这是 [PlayRetro](https://github.com/branches78/PlayRetro) 的修改版，用来把游戏、封面、预览视频和模拟核心放在 NAS 上。安卓手机、平板或电视安装本应用后，通过局域网 SMB 浏览游戏库。扫描时只登记游戏，真正开始玩时才读取当前这一款。

![横屏首页：左侧预览，右侧一屏 15 个游戏封面](docs/images/nas-home.png)

横屏时左侧显示当前游戏的标志、介绍和预览视频，右侧一屏显示 15 个封面。同一款游戏的不同版本会合并成一张卡片，右上角标出版本数量。顶部按机种切换。没有游戏的机种不会出现。

本项目基于 PlayRetro 和 [Lemuroid](https://github.com/Swordfish90/Lemuroid)，按 GNU GPL v3 发布，见 `COPYING`。

## 准备 NAS

1. 在 NAS 或 Ubuntu 上建一个目录，例如 `/mnt/data/Games`。
2. 用 Samba 把它共享出去。共享名建议用 `Games`。
3. 打开共享的读写权限，并给一个可以访问该共享的账号。
4. 确认安卓设备和 NAS 在同一网络，或者至少能访问 NAS 的 IP。

Windows 上可以用 `\\NAS地址\Games` 检查共享是否能打开。

## 游戏库目录

把游戏按机种放进共享根目录。路径里只要有下面这些文件夹名，扫描就会按目录和扩展名直接入库，不再逐个读取文件内容：

| 文件夹 | 机种 |
|---|---|
| `nes` | 红白机 |
| `fbneo` | 街机 |
| `md` | MD / Mega Drive |
| `snes` | 超任 |
| `gb` | Game Boy |
| `gbc` | Game Boy Color |
| `gba` | GBA |
| `psx` | PlayStation |
| `nds` | Nintendo DS |
| `psp` | PSP |
| `n64` | Nintendo 64 |
| `pce` | PC Engine |
| `sms` | Master System |
| `gg` | Game Gear |
| `ws` | WonderSwan |
| `wsc` | WonderSwan Color |
| `ngp` | Neo Geo Pocket |
| `ngc` | Neo Geo Pocket Color |
| `dos` | DOS |

`ngc` 是 Neo Geo Pocket Color，不要把 GameCube 游戏放进去。`cores` 目录不会被当成游戏扫描。

推荐目录：

```text
Games/
  nes/
    超级马里奥1.zip
    超级马里奥1.jpg
    超级马里奥1.mp4
    超级马里奥1.txt
    超级马里奥1.logo.png
  fbneo/
    kof98.zip
    kof98.jpg
  md/
    MD/
      某个游戏.zip
  cores/
    pr-1.0.2/
      arm64-v8a/
      armeabi-v7a/
      x86_64/
      x86/
    ppsspp.zip
```

子目录可以继续往下分，例如 `md/MD/`。机种文件夹名必须出现在路径中。

常见游戏文件：

- 卡带和街机：`.zip`、`.nes`、`.sfc`、`.md`、`.gb`、`.gba`、`.nds` 等
- PlayStation：`.chd`、`.cue`、`.pbp`
- PSP：`.iso`、`.cso`、`.pbp`

街机游戏请使用当前 FBNeo 核心能识别的 ROM。需要额外 BIOS、且与该核心不匹配的合集不要放进 `fbneo`。`neogeo.zip` 不会被登记成一款游戏。

## 封面、介绍和预览视频

这些文件和 ROM 放在一起，文件名与 ROM 去掉扩展名后相同：

| 文件 | 作用 |
|---|---|
| `游戏名.jpg` / `.png` / `.webp` | 封面 |
| `游戏名.mp4` | 首页预览视频，静音循环播放 |
| `游戏名.txt` | 介绍文字 |
| `游戏名.logo.png` | 首页标志。没有标志时显示游戏名 |

封面也可以放在 ROM 同目录的 `covers` 文件夹，或共享根目录的 `covers` 文件夹。

如果合集目录里有天马 / Pegasus 的 `metadata.pegasus.txt`，应用会读取其中的介绍、厂商和 logo。

## 模拟核心

核心版本必须是 `pr-1.0.2`。文件名保持 libretro 的 Android 库名，例如：

```text
Games/cores/pr-1.0.2/arm64-v8a/libfceumm_libretro_android.so
```

按设备准备对应架构：

| 设备 | 目录 |
|---|---|
| 大多数手机、电视盒子 | `arm64-v8a` |
| 较老的 32 位 ARM 设备 | `armeabi-v7a` |
| 常见安卓模拟器 | `x86_64` |
| 较老的 x86 模拟器 | `x86` |

PSP 还需要 `Games/cores/ppsspp.zip`。

应用会先从 NAS 复制当前设备架构的核心，并按内置校验值检查。NAS 上没有对应核心时，再尝试从网络下载。核心文件必须与 `pr-1.0.2` 一致，否则校验失败，游戏无法启动。

常用核心：

| 机种 | 核心文件 |
|---|---|
| 红白机 | `libfceumm_libretro_android.so` |
| 街机 | `libfbneo_libretro_android.so` |
| MD、Master System、Game Gear | `libgenesis_plus_gx_libretro_android.so` |
| 超任 | `libsnes9x_libretro_android.so` |
| GB / GBC | `libgambatte_libretro_android.so` |
| GBA | `libmgba_libretro_android.so` |
| NDS | `libmelonds_libretro_android.so`（Android 7 以下使用 `libdesmume_libretro_android.so`） |
| PlayStation | `libpcsx_rearmed_libretro_android.so` |
| PSP | `libppsspp_libretro_android.so` |
| PC Engine | `libmednafen_pce_fast_libretro_android.so` |
| DOS | `libdosbox_pure_libretro_android.so` |

## 在安卓设备上连接

1. 安装本仓库编译出的 APK，需要 Android 5.1 或更高版本。
2. 打开右上角菜单，进入 **设置 > 游戏 > 目录**。
3. 选择 **网络文件夹 (SMB)**。
4. 填写：
   - **服务器**：NAS 的 IP，例如 `192.168.1.10`
   - **路径**：只填共享名，例如 `Games`。如果游戏在共享下的子目录，写成 `Games/子目录`。不要填写 NAS 上的磁盘路径，例如 `/mnt/data/Games`
   - 共享需要账号时，打开 **使用身份验证**，填写用户名和密码
5. 点 **测试连接**，成功后再保存。保存后会开始扫描。
6. 以后新增或删除游戏，到 **设置 > 游戏 > 重新扫描**。

扫描只建立游戏列表，并读取封面。它不会把全部 ROM 下载到设备上。

## 开始游戏

- 点一下封面：选中，并在左侧显示介绍和预览。
- 只有一个版本时，再点一次已选中的封面，或点左侧预览区：开始游戏。
- 有多个版本时，再点一次会展开这款游戏的各个版本。选中某个版本后再点一次，或点左侧预览区，开始这个版本。返回键回到原来的列表。
- 手柄：方向键移动，A / 确认键打开或开始，L1 / L2 上一机种，R1 / R2 下一机种。版本列表里按 B 或返回键回到原来的列表。

开始游戏时会准备核心和当前 ROM。准备页显示进度和预计剩余时间。**设置 > 游戏 > 直接加载游戏** 默认开启；支持的机种会尽量直接从 NAS 读取。关闭后，会先把这一款下载到设备再启动。

游戏离开前台后会关闭。再开另一款游戏前，不需要手动清理后台。

PlayStation、部分街机和其他需要 BIOS 的机种，仍要把对应 BIOS 放到游戏库中，并保证与核心匹配。

## 编译

需要 JDK 21 和 Android SDK：

```bat
gradlew.bat :lemuroid-app:assembleFreeDynamicDebug
```

生成的调试包在：

```text
lemuroid-app/build/outputs/apk/freeDynamic/debug/lemuroid-app-free-dynamic-debug.apk
```

正式包需要自行准备 `keystore.properties`，其中包含 `storeFile`、`storePassword`、`keyAlias` 和 `keyPassword`。这个文件不要提交到仓库。

## 许可

继续使用 PlayRetro / Lemuroid 的 GPL-3.0 许可。模拟核心来自 libretro，许可见各核心自己的仓库。
