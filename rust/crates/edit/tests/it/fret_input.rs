//! Ported from the Kotlin `FretInputBufferTest`.
use guitarcraft_edit::{FretInputBuffer, ScoreCursor};

const A: ScoreCursor = ScoreCursor { track_index: 0, bar_index: 0, voice_index: 0, beat_index: 0, string: 1 };
const B: ScoreCursor = ScoreCursor { track_index: 0, bar_index: 0, voice_index: 0, beat_index: 1, string: 1 };

/// Feeds `(digit, ms, cursor)` keys and returns the frets they give.
fn keys(buffer: &mut FretInputBuffer, input: &[(u8, i64, ScoreCursor)]) -> Vec<i32> {
    input.iter().map(|&(digit, ms, cursor)| buffer.on_digit(digit, ms, 24, cursor)).collect()
}

#[test]
fn single_digit_entry_returns_digit() {
    let mut b = FretInputBuffer::default();
    assert_eq!(keys(&mut b, &[(0, 100, A)]), [0]);
    b.reset();
    assert_eq!(keys(&mut b, &[(7, 200, A)]), [7]);
}

#[test]
fn valid_two_digit_frets_combine_within_timeout() {
    let mut b = FretInputBuffer::default();
    assert_eq!(keys(&mut b, &[(1, 1000, A), (2, 1200, A), (2, 2000, A), (4, 2650, A), (0, 3000, A), (5, 3100, A)]), [1, 12, 2, 24, 0, 5]);
}

#[test]
fn overflow_resets_pending_digit_to_latest_digit() {
    let mut b = FretInputBuffer::default();
    assert_eq!(keys(&mut b, &[(3, 100, A), (5, 200, A), (1, 300, A), (9, 400, A)]), [3, 5, 1, 19]);
}

#[test]
fn timeout_expiration_resets_pending_digit() {
    let mut b = FretInputBuffer::default();
    assert_eq!(keys(&mut b, &[(1, 1000, A), (2, 1651, A), (1, 1800, A)]), [1, 2, 21]);
}

#[test]
fn cursor_change_resets_pending_digit() {
    let mut b = FretInputBuffer::default();
    assert_eq!(keys(&mut b, &[(1, 1000, A), (2, 1100, B), (3, 1200, B)]), [1, 2, 23]);
}

#[test]
fn third_digit_after_completed_two_digit_fret_starts_new_sequence() {
    let mut b = FretInputBuffer::default();
    assert_eq!(keys(&mut b, &[(1, 100, A), (2, 200, A), (1, 300, A), (5, 400, A)]), [1, 12, 1, 15]);
}

#[test]
fn reset_clears_pending_state() {
    let mut b = FretInputBuffer::default();
    assert_eq!(keys(&mut b, &[(1, 100, A)]), [1]);
    b.reset();
    assert_eq!(keys(&mut b, &[(2, 150, A)]), [2]);
}

/// Kotlin throws on a digit above 9; here it counts as 9 so a key handler cannot crash.
#[test]
fn digit_above_nine_counts_as_nine() {
    let mut b = FretInputBuffer::default();
    assert_eq!(keys(&mut b, &[(10, 100, A), (1, 900, A), (250, 950, A)]), [9, 1, 19]);
}
