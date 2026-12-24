use super::*;

// Order matches SetupFlow.java. The icon indices reuse the control center symbols.
const PAGES: [(&str, &str, &str, i32); 12] = [
    ("", "", "", -1),
    (
        "altvOS 设置",
        "使用遥控器方向键选择操作，按 OK 确认。按「返回」可稍后设置。",
        "继续",
        -1,
    ),
    (
        "Wi-Fi 网络",
        "为显示网络名称并搜索附近网络，Android 需要精确位置权限。",
        "允许",
        4,
    ),
    (
        "Bluetooth",
        "请允许访问附近设备，以显示已连接的遥控器、耳机和手柄。",
        "允许",
        14,
    ),
    (
        "推荐",
        "允许访问电视节目指南后，主屏幕可显示 Android TV 应用分享的推荐内容。",
        "允许",
        15,
    ),
    (
        "头像照片",
        "要将自己的照片设为头像，需要联系人权限。altvOS 仅读取本机「我」的个人资料照片。",
        "使用照片",
        2,
    ),
    (
        "屏幕定时器",
        "请允许 altvOS 修改系统设置，以便从控制中心直接设置屏幕关闭时间。",
        "打开设置",
        1,
    ),
    (
        "勿扰模式",
        "请允许 altvOS 管理「勿扰模式」，以便从控制中心开启静音。",
        "打开设置",
        5,
    ),
    (
        "电源菜单",
        "请在「无障碍」中开启「altvOS · 电源菜单」。该服务仅打开关机菜单，不读取屏幕内容。",
        "打开设置",
        3,
    ),
    (
        "altvOS 更新",
        "请允许从此来源安装应用以更新 altvOS，每次安装都需在 Android 中确认。",
        "打开设置",
        16,
    ),
    (
        "主屏幕",
        "将 altvOS 设为默认主屏幕？设置后遥控器 Home 键将打开 altvOS。",
        "选择 altvOS",
        0,
    ),
    ("", "", "", -1),
];

impl State {
    pub(super) fn setup(&mut self, ui: &Launcher, command: i32) {
        let status = self
            .android
            .call(|env, a| {
                env.call_method(a, "setupAction", "(I)I", &[JValue::Int(command)])?
                    .i()
            })
            .unwrap_or(-1);
        ui.set_setup_waiting(status == -2);
        if status == -2 {
            return;
        }
        let index = status % 100;
        let Some(&(title, body, button, icon)) = PAGES.get(index as usize) else {
            if ui.get_setup_page() >= 0 {
                ui.set_setup_page(-1);
                self.android.avatar(ui);
                self.sync_focus_inner(ui, true);
            }
            return;
        };
        let declined = status >= 100;
        ui.set_setup_title(title.into());
        ui.set_setup_body(body.into());
        ui.set_setup_icon(icon);
        ui.set_setup_button(
            if declined {
                "重试"
            } else {
                button
            }
            .into(),
        );
        ui.set_setup_declined(declined);
        ui.set_setup_secondary(declined);
        ui.set_setup_page(index);
    }
}
