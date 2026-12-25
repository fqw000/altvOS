#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub(crate) enum Focus {
    App(usize),
    Profile,
    None,
}

impl Focus {
    pub(crate) fn after_refresh(
        self,
        retained_index: Option<usize>,
        count: usize,
        allow_profile: bool,
    ) -> Self {
        match self {
            Self::Profile if allow_profile => Self::Profile,
            _ if count > 0 => Self::App(retained_index.unwrap_or(0)),
            _ if allow_profile => Self::Profile,
            _ => Self::None,
        }
    }

    pub(crate) fn move_by(
        self,
        dx: i32,
        dy: i32,
        columns: usize,
        count: usize,
        allow_profile: bool,
    ) -> Self {
        match self {
            Self::Profile if dy > 0 && count > 0 => Self::App(0),
            Self::App(index) => {
                let column = index % columns;
                match (dx, dy) {
                    (-1, 0) if column > 0 => Self::App(index - 1),
                    (1, 0) if column + 1 < columns && index + 1 < count => Self::App(index + 1),
                    (0, -1) if index >= columns => Self::App(index - columns),
                    (0, -1) if allow_profile => Self::Profile,
                    (0, 1) if index - column + columns < count => {
                        Self::App((index + columns).min(count - 1))
                    }
                    _ => self,
                }
            }
            _ => self,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::Focus::{App, None, Profile};

    #[test]
    fn moves_in_four_directions_without_wrapping_at_row_edges() {
        assert_eq!(App(0).move_by(1, 0, 5, 12, false), App(1));
        assert_eq!(App(1).move_by(-1, 0, 5, 12, false), App(0));
        assert_eq!(App(4).move_by(1, 0, 5, 12, false), App(4));
        assert_eq!(App(5).move_by(-1, 0, 5, 12, false), App(5));
        assert_eq!(App(6).move_by(0, -1, 5, 12, false), App(1));
        assert_eq!(App(9).move_by(0, 1, 5, 12, false), App(11));
        assert_eq!(App(11).move_by(0, 1, 5, 12, false), App(11));
    }

    #[test]
    fn reaches_profile_and_returns_to_grid() {
        assert_eq!(App(2).move_by(0, -1, 5, 8, true), Profile);
        assert_eq!(Profile.move_by(0, 1, 5, 8, true), App(0));
        assert_eq!(Profile.move_by(0, 1, 5, 0, true), Profile);
    }

    #[test]
    fn restores_selection_or_falls_back_after_refresh() {
        assert_eq!(App(3).after_refresh(Some(2), 8, false), App(2));
        assert_eq!(App(3).after_refresh(Option::None, 8, false), App(0));
        assert_eq!(Profile.after_refresh(Option::None, 8, false), App(0));
        assert_eq!(None.after_refresh(Option::None, 0, true), Profile);
        assert_eq!(App(3).after_refresh(Option::None, 0, false), None);
    }
}

pub(crate) fn relocate<T>(items: &mut Vec<T>, from: usize, to: usize) {
    if from != to {
        let item = items.remove(from);
        items.insert(to, item);
    }
}

#[test]
fn move_between_rows_and_cancel() {
    let original = (0..13).collect::<Vec<_>>();
    let mut items = original.clone();
    relocate(&mut items, 2, 12);
    assert_eq!(&items[..6], &[0, 1, 3, 4, 5, 6]);
    relocate(&mut items, 12, 2);
    assert_eq!(items, original);
}

/// Bottom circular strip in display order: 搜索(11) · 小米设置(14) · ADB(13) ·
/// 输入源(15) · 游戏(8) · 无障碍(9) · 安全(10). Left/right wraps around.
const BOTTOM: [i32; 7] = [11, 14, 13, 15, 8, 9, 10];

fn bottom_index(control: i32) -> i32 {
    BOTTOM.iter().position(|&i| i == control).map_or(-1, |v| v as i32)
}

pub(crate) fn panel_move(current: i32, dx: i32, dy: i32) -> i32 {
    // Top row: 主页(0) · 设置(1) · 用户(2).
    match current {
        0 | 1 | 2 => {
            return match (dx, dy) {
                (-1, 0) => (current - 1).max(0),
                (1, 0) => (current + 1).min(2),
                (0, 1) => if current == 0 { 3 } else { 4 },
                (0, -1) => current,
                _ => current,
            };
        }
        _ => {}
    }
    let bottom = bottom_index(current);
    if bottom >= 0 {
        return match (dx, dy) {
            (-1, 0) => BOTTOM[((bottom + 6) % 7) as usize],
            (1, 0) => BOTTOM[((bottom + 1) % 7) as usize],
            // Upper grid: left half sits over 音频(6), right half over 休眠(7).
            (0, -1) => if bottom < 4 { 6 } else { 7 },
            (0, 1) => 12,
            _ => current,
        };
    }
    // Left, right, up and down for the remaining grid cells.
    const LINKS: [[i32; 4]; 9] = [
        /* 3 关机 */ [3, 4, 0, 6],
        /* 4 Wi-Fi */ [3, 3, 1, 7],
        /* 5 勿扰 */ [5, 5, 2, 7],
        /* 6 音频 */ [6, 7, 3, 11],
        /* 7 休眠 */ [6, 6, 4, 10],
        /* 12 隐藏的应用 */ [12, 12, 11, 12],
        /* 13 ADB */ [14, 15, 7, 12],
        /* 14 小米设置 */ [11, 13, 7, 12],
        /* 15 输入源 */ [13, 8, 7, 12],
    ];
    let index = match current {
        3..=7 => (current - 3) as usize,
        12 => 5,
        13..=15 => (current - 7) as usize,
        _ => return current,
    };
    let direction = match (dx, dy) {
        (-1, 0) => 0,
        (1, 0) => 1,
        (0, -1) => 2,
        (0, 1) => 3,
        _ => return current,
    };
    LINKS[index][direction]
}

#[test]
fn all_controls_reachable() {
    let mut seen = vec![1];
    let mut i = 0;
    while i < seen.len() {
        for (x, y) in [(0, 1), (0, -1), (1, 0), (-1, 0)] {
            let next = panel_move(seen[i], x, y);
            if !seen.contains(&next) {
                seen.push(next);
            }
        }
        i += 1;
    }
    assert_eq!(seen.len(), 16);
}

#[test]
fn bottom_strip_wraps_in_both_directions() {
    assert_eq!(panel_move(11, -1, 0), 10);
    assert_eq!(panel_move(10, 1, 0), 11);
    assert_eq!(panel_move(11, 1, 0), 14);
    assert_eq!(panel_move(14, 1, 0), 13);
    assert_eq!(panel_move(13, 1, 0), 15);
    assert_eq!(panel_move(15, 1, 0), 8);
    assert_eq!(panel_move(8, 1, 0), 9);
    assert_eq!(panel_move(9, 1, 0), 10);
}
