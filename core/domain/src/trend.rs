//! Smoothed weight trend (exponential moving average), so daily water noise doesn't dominate.

use crate::Day;

/// Smoothing per day: each new weigh-in moves the trend 10 % of the way to it.
pub const DEFAULT_ALPHA: f64 = 0.1;

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct TrendPoint {
    pub day: Day,
    pub weight_kg: f64,
    pub trend_kg: f64,
}

/// Exponentially smoothed trend over weigh-ins (any order, gaps allowed).
///
/// For a gap of `g` days the smoothing factor becomes `1 − (1 − alpha)^g`, which is what
/// you'd get by carrying the trend through the missing days. Duplicate days keep the last value.
pub fn ema_trend(weigh_ins: &[(Day, f64)], alpha: f64) -> Vec<TrendPoint> {
    let mut sorted: Vec<(Day, f64)> = weigh_ins.to_vec();
    sorted.sort_by_key(|(d, _)| *d);
    sorted.dedup_by(|later, earlier| {
        if later.0 == earlier.0 {
            earlier.1 = later.1;
            true
        } else {
            false
        }
    });

    let mut out: Vec<TrendPoint> = Vec::with_capacity(sorted.len());
    for (day, w) in sorted {
        let trend = match out.last() {
            None => w,
            Some(prev) => {
                let gap = day.days_since(prev.day);
                let a = 1.0 - (1.0 - alpha).powi(gap);
                prev.trend_kg + a * (w - prev.trend_kg)
            }
        };
        out.push(TrendPoint {
            day,
            weight_kg: w,
            trend_kg: trend,
        });
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn first_point_starts_the_trend() {
        let t = ema_trend(&[(Day(0), 80.0)], DEFAULT_ALPHA);
        assert_eq!(t[0].trend_kg, 80.0);
    }

    #[test]
    fn smooths_noise() {
        let data: Vec<(Day, f64)> = (0..30)
            .map(|i| (Day(i), if i % 2 == 0 { 81.0 } else { 79.0 }))
            .collect();
        let t = ema_trend(&data, DEFAULT_ALPHA);
        let last = t.last().unwrap().trend_kg;
        assert!((last - 80.0).abs() < 0.2, "{last}");
    }

    #[test]
    fn gap_equals_carrying_through_missing_days() {
        let gapped = ema_trend(&[(Day(0), 80.0), (Day(3), 77.0)], DEFAULT_ALPHA);
        // Same as three daily steps towards 77.
        let mut t = 80.0;
        for _ in 0..3 {
            t += DEFAULT_ALPHA * (77.0 - t);
        }
        assert!((gapped[1].trend_kg - t).abs() < 1e-9);
    }

    #[test]
    fn unsorted_and_duplicate_days() {
        let t = ema_trend(&[(Day(2), 79.0), (Day(0), 80.0), (Day(2), 78.0)], DEFAULT_ALPHA);
        assert_eq!(t.len(), 2);
        assert_eq!(t[0].day, Day(0));
        assert_eq!(t[1].weight_kg, 78.0);
    }
}
