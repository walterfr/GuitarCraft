//! Two-digit fret entry from the keyboard: `1` then `2` on the same cursor within the timeout gives fret 12.

use crate::ScoreCursor;

#[derive(Clone, Debug)]
pub struct FretInputBuffer {
    timeout_ms: i64,
    pending: Option<i32>,
    last_ms: i64,
    last_cursor: Option<ScoreCursor>,
}

impl Default for FretInputBuffer {
    fn default() -> Self {
        Self::new(650)
    }
}

impl FretInputBuffer {
    pub fn new(timeout_ms: i64) -> Self {
        Self { timeout_ms, pending: None, last_ms: 0, last_cursor: None }
    }

    /// The fret to set for a digit key (digits above 9 count as 9): the two-digit fret when it follows a digit on
    /// the same cursor in time and fits on the neck, otherwise the digit itself, clamped to `max_fret`.
    pub fn on_digit(&mut self, digit: u8, now_ms: i64, max_fret: i32, cursor: ScoreCursor) -> i32 {
        let digit = i32::from(digit.min(9));
        let max_fret = max_fret.max(0);
        if let Some(first) = self.pending
            && self.last_cursor == Some(cursor)
            && now_ms - self.last_ms <= self.timeout_ms
        {
            let combined = first * 10 + digit;
            if combined <= max_fret {
                self.reset();
                return combined;
            }
        }
        self.pending = Some(digit);
        self.last_ms = now_ms;
        self.last_cursor = Some(cursor);
        digit.clamp(0, max_fret)
    }

    pub fn reset(&mut self) {
        self.pending = None;
        self.last_ms = 0;
        self.last_cursor = None;
    }
}
