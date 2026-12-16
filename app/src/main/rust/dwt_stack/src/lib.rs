//! DWT-Drizzle CPU core and Android registration boundary.

#![allow(dead_code)]

pub mod backend;
pub mod config;
pub mod detection;
pub mod drizzle;
pub mod error;
pub mod frame;
pub mod geometry;
pub mod jni_api;
pub mod pws;
pub mod register;
pub mod rfield;
pub mod shift_add;
pub mod streaming;

pub use config::{DrizzleConfig, PwsConfig, RejectionConfig};
pub use drizzle::{CanvasPlan, DrizzleAccumulator, DrizzleResult, Shift, SimilarityCanvasPlan};
pub use error::{BackendError, BackendResult};
pub use frame::{Frame, ImageShape};
pub use geometry::{SimilarityTransform, invert_affine, plan_transformed_canvas};
pub use pws::{FrameMetrics, PwsWeights, StackResult, derive_pws_weights, stack_aligned};
pub use shift_add::StreamingPwsShiftAdd;
pub use streaming::{StreamingDrizzle, StreamingMetrics, metrics_from_stars};
