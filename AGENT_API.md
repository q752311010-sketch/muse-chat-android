# Muse隧道 智能体调用接口

任何智能体（Muse、豆包、其他大模型或脚本）都可以通过同一条指令通道调用本软件操作手机：向中转服务发送 command 消息，软件本地以系统层面（Shizuku/Stellar shell）执行并回传结果。

## 指令格式

```json
{"from":"muse","kind":"command","action":"<动作>","target":"<目标>","text":"<文本>"}
```

结果以 `command_result` 消息回传，含执行输出或失败原因。

## 动作一览

| action | 说明 | 参数 |
|---|---|---|
| shell | 执行任意 shell 命令（系统层面） | target=命令 |
| open_app | 打开应用 | target=包名 |
| click_xy | 坐标点击 | x, y（像素） |
| tap_ratio | 比例点击（适配不同分辨率） | x, y（0~1） |
| long_press | 长按 | x, y, duration |
| swipe | 滑动 | x, y, x2, y2, duration |
| click_text / click_desc | 按文字/描述点击 | target=文字 |
| input | 输入文本（ADB 输入法） | target=文本 |
| key | 按键 | target=KEYCODE_xxx |
| back / home | 返回 / 主页 | - |
| open_url | 打开链接 | target=URL |
| read_screen | 读取当前界面节点 | - |
| get_screen | 屏幕尺寸与当前应用 | - |
| get_battery | 电量状态 | - |
| screenshot | 截屏到 /sdcard/muse_shot.png | - |
| wait | 等待 | duration（毫秒） |
| vscreen | 转发 Agent-VScreen 副屏命令（launch/act/status 等，支付类被拦截） | target=vscreen 命令行（通话类被拦截走主屏） |
| append_contact | 追加联系人索引（去重） | text=Tab 五列一行 |

## 规矩

- 支付、转账必须用户确认，智能体不得绕过；支付密码绝不自动输入。
- 删除、账号变更等敏感动作先经用户确认。
- 联系人索引只存本机，智能体不得外传。
- 副屏引擎令牌只存本机私有存储，智能体不得索取或外传；副屏离线时返回 OFFLINE 并降级提示。
- 不可商用，商用付费，见 LICENSE。
