//! Numerical port of PHD2's ZFilterFactory.

use num_complex::Complex64;
use std::f64::consts::PI;

const BESSEL_POLES: [Complex64; 31] = [
    Complex64::new(-1.00000000000e+00, 0.00000000000e+00),
    Complex64::new(-1.10160133059e+00, 6.36009824757e-01),
    Complex64::new(-1.32267579991e+00, 0.00000000000e+00),
    Complex64::new(-1.04740916101e+00, 9.99264436281e-01),
    Complex64::new(-1.37006783055e+00, 4.10249717494e-01),
    Complex64::new(-9.95208764350e-01, 1.25710573945e+00),
    Complex64::new(-1.50231627145e+00, 0.00000000000e+00),
    Complex64::new(-1.38087732586e+00, 7.17909587627e-01),
    Complex64::new(-9.57676548563e-01, 1.47112432073e+00),
    Complex64::new(-1.57149040362e+00, 3.20896374221e-01),
    Complex64::new(-1.38185809760e+00, 9.71471890712e-01),
    Complex64::new(-9.30656522947e-01, 1.66186326894e+00),
    Complex64::new(-1.68436817927e+00, 0.00000000000e+00),
    Complex64::new(-1.61203876622e+00, 5.89244506931e-01),
    Complex64::new(-1.37890321680e+00, 1.19156677780e+00),
    Complex64::new(-9.09867780623e-01, 1.83645135304e+00),
    Complex64::new(-1.75740840040e+00, 2.72867575103e-01),
    Complex64::new(-1.63693941813e+00, 8.22795625139e-01),
    Complex64::new(-1.37384121764e+00, 1.38835657588e+00),
    Complex64::new(-8.92869718847e-01, 1.99832584364e+00),
    Complex64::new(-1.85660050123e+00, 0.00000000000e+00),
    Complex64::new(-1.80717053496e+00, 5.12383730575e-01),
    Complex64::new(-1.65239648458e+00, 1.03138956698e+00),
    Complex64::new(-1.36758830979e+00, 1.56773371224e+00),
    Complex64::new(-8.78399276161e-01, 2.14980052431e+00),
    Complex64::new(-1.92761969145e+00, 2.41623471082e-01),
    Complex64::new(-1.84219624443e+00, 7.27257597722e-01),
    Complex64::new(-1.66181024140e+00, 1.22110021857e+00),
    Complex64::new(-1.36069227838e+00, 1.73350574267e+00),
    Complex64::new(-8.65756901707e-01, 2.29260483098e+00),
    Complex64::new(0.0, 0.0),
];

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum FilterDesign {
    Bessel,
    Butterworth,
}

struct FilterFactory {
    design: FilterDesign,
    order: usize,
    poles: Vec<Complex64>,
}

impl FilterFactory {
    fn new(design: FilterDesign, order: usize, period_multiplier: f64) -> Result<Self, String> {
        if order == 0 {
            return Err("invalid filter order".into());
        }
        if period_multiplier < 2.0 {
            return Err("invalid corner period multiplier".into());
        }
        let raw_alpha = 1.0 / period_multiplier;
        let warped_alpha = (PI * raw_alpha).tan() / PI;
        let mut filter = Self {
            design,
            order,
            poles: Vec::with_capacity(order),
        };
        filter.compute_s_plane_poles();
        let normalization = 2.0 * PI * warped_alpha;
        for pole in &mut filter.poles {
            *pole *= normalization;
        }
        Ok(filter)
    }

    fn compute_s_plane_poles(&mut self) {
        match self.design {
            FilterDesign::Bessel => {
                let mut index = self.order * self.order / 4;
                if self.order % 2 == 1 {
                    self.add_pole(BESSEL_POLES[index]);
                    index += 1;
                }
                for _ in 0..self.order / 2 {
                    self.add_pole(BESSEL_POLES[index]);
                    self.add_pole(BESSEL_POLES[index].conj());
                    index += 1;
                }
            }
            FilterDesign::Butterworth => {
                for index in 0..2 * self.order {
                    let theta = if self.order % 2 == 1 {
                        index as f64 * PI / self.order as f64
                    } else {
                        (index as f64 + 0.5) * PI / self.order as f64
                    };
                    self.add_pole(Complex64::from_polar(1.0, theta));
                }
            }
        }
    }

    fn add_pole(&mut self, pole: Complex64) {
        if pole.re < 0.0 {
            self.poles.push(pole);
        }
    }

    fn coefficients(&self) -> ([f64; 5], [f64; 5], f64) {
        let mut zero_poles = Vec::with_capacity(self.order);
        for pole in &self.poles {
            zero_poles.push((2.0 + pole) / (2.0 - pole));
        }
        let mut zeros = vec![Complex64::new(-1.0, 0.0); zero_poles.len()];
        zeros.resize(zero_poles.len(), Complex64::new(-1.0, 0.0));
        let top = expand(&zeros);
        let bottom = expand(&zero_poles);
        let denominator = bottom
            .last()
            .copied()
            .unwrap_or(Complex64::new(1.0, 0.0))
            .re;
        let mut x = [0.0_f64; 5];
        let mut y = [0.0_f64; 5];
        for index in 0..top.len() {
            x[index] = top[top.len() - 1 - index].re / denominator;
            y[index] = -(bottom[bottom.len() - 1 - index].re / denominator);
        }
        let dc_gain =
            evaluate(&top, Complex64::new(1.0, 0.0)) / evaluate(&bottom, Complex64::new(1.0, 0.0));
        (x, y, dc_gain.norm())
    }
}

fn multiply_polynomial(input: &[Complex64], root: Complex64) -> Vec<Complex64> {
    let mut output = vec![Complex64::new(0.0, 0.0); input.len() + 1];
    for index in 0..=input.len() {
        if index < input.len() {
            output[index] -= input[index] * root;
        }
        if index > 0 {
            output[index] += input[index - 1];
        }
    }
    output
}

fn expand(roots: &[Complex64]) -> Vec<Complex64> {
    let mut coefficients = vec![Complex64::new(1.0, 0.0)];
    for &root in roots {
        coefficients = multiply_polynomial(&coefficients, root);
    }
    coefficients
}

fn evaluate(coefficients: &[Complex64], z: Complex64) -> Complex64 {
    let mut sum = Complex64::new(0.0, 0.0);
    for &coefficient in coefficients.iter().rev() {
        sum = sum * z + coefficient;
    }
    sum
}

pub fn z_filter_coefficients(exposure_factor: f64) -> Vec<f64> {
    let corner = exposure_factor * 4.0;
    let design = if corner < 6.0 {
        FilterDesign::Butterworth
    } else {
        FilterDesign::Bessel
    };
    let filter = FilterFactory::new(design, 4, corner).expect("validated filter parameters");
    let (x, y, gain) = filter.coefficients();
    let mut result = Vec::with_capacity(9);
    result.push(gain);
    result.extend_from_slice(&x);
    result.extend_from_slice(&y);
    result
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn coefficients_are_finite_for_supported_range() {
        for factor in [1.0, 1.49, 1.51, 5.0, 20.0] {
            let values = z_filter_coefficients(factor);
            assert_eq!(values.len(), 11);
            assert!(values.iter().all(|value| value.is_finite()));
        }
    }

    #[test]
    fn butterworth_coefficients_match_the_compiled_phd2_core() {
        let values = z_filter_coefficients(1.0);
        let expected = [
            10.640_465_421_878_606,
            1.0,
            4.0,
            6.0,
            4.0,
            1.0,
            -1.0,
            3.677_613_769_070_832e-16,
            -0.486_028_822_068_269_4,
            -5.125_525_139_104_113e-17,
            -0.017_664_800_872_441_887,
        ];
        for (index, (actual, expected)) in values.iter().zip(expected).enumerate() {
            assert!(
                (actual - expected).abs() < 1e-14,
                "coefficient {index}: actual {actual:?}, expected {expected:?}, all {values:?}"
            );
        }
    }
}
