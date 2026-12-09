# Pixel_Tablet 原 APK 离页复核

使用同一原签插件 c2108fc157801096381ba31c2e9b152fd89a7a53398ea40a7926b93a41c706b8，原 APK 为 edc96fe9453ac51a502c7492e3906f0e6ea8a4bd51f3d896413d92ad6272a24e。通过前台工具箱进入插件、选择本地真实文件，在自绘控件中开启循环并点击播放。原始输入和设备上实际安装的 SHA-256 记录在 inputs.sha256 和 installed-inputs.sha256。

| 操作 | 估算点击 PTS（秒） | 工具箱首次连续两帧可辨认（秒） | 样片 440 Hz 最后检出窗口中心（秒） | 同轨 +0.3 / +0.7 / +1 / +2 / +3 秒 |
| --- | ---: | ---: | ---: | --- |
| 点击暂停 | 5.708 | — | 5.980 | paused / paused / paused / paused / paused |
| Android 返回 | 5.851 | 6.230 | 6.828 | started / started / paused / absent / absent |
| 再开页面并返回 | 5.708 | 6.096 | 6.684 | started / started / absent / absent / absent |

点击真实导航键后，Android 很快将前台交给 MainActivity。两次样片声音均持续到工具箱可见后约 0.6 秒，较原生点击暂停后约 0.27 秒的输出尾音更长。0.7 秒采样时两个对应的 FolderSpan AudioTrack 仍为 started。第 2 秒起均已移除。Android 事件日志表明两次 PluginHostActivity 的 onPause 到 onStop 分别间隔 0.835 秒与 0.907 秒，ExoPlayer 的 Release 出现在 onStop 后 0.101 秒和 0.051 秒。原 APK 存在退出动画期间的延迟关停，两次均未发现销毁数秒后仍持续播放。

scrcpy 取得设备系统输出原始 FLAC，与视频共同封装在各 av-* 子目录的 capture.mkv。每个控制过程均已辨认出 1 秒以上前置样片声，保留点击后 3 秒以上真实 PCM。三份 FLAC 分别包含 125、125、124 个 4096 样本帧，头部帧号连续。独立 shell UID 的低电平 997 Hz 校验音在目标区间内持续可检出。直接按真实 FLAC 样本分析与包 PTS 对齐，未补零。时间戳有抖动，三份素材全程最大正 PTS 缝隙分别为 49、45、92 毫秒；每个频谱窗口长 50 毫秒。点击时刻由录屏中 450 毫秒标记与输入单调时钟配准。音轨采样报告保留每次 dumpsys 的起止时间。早期 back-1 等 WebM 诊断不参与结论。

复跑时在对应独立 evidence 根目录执行 control/android 脚本，ADB 仅绑定私有网络命名空间中的 emulator-5584。在插件窗口运行 control/select-audio，然后以新的记录名执行 control/avrecord.py 名称 pause 180 565，恢复播放后执行 control/avrecord.py 名称 back 1034 862；再次从工具箱打开插件重复返回。对每个记录运行 control/avanalyse.py evidence/名称，以 control/verify-pcm.py evidence 校验序列和 PCM。真实返回上屏由 frames.tsv 描述，状态见 tracks-*.json，时钟见 clock.json、timecal.json，生命周期、释放见 lifecycle.log、exoplayer.log。定量汇总在 pcm-summary.json。
