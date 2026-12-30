# Phone main camera plate-solving dataset

[简体中文](../../phone-solve-dataset/README.md) | **English** · [Documentation](../INDEX.md)

Original frames can reveal the site and time of capture. Keep all DNG, FITS and JPEG originals in controlled storage. Only this checklist and de-identified regression results belong in the public repository.

## First capture batch

- Use a main camera with an equivalent focal length of about 23–26 mm. Record the Camera2 ID and the mapping between logical and physical cameras.
- Use 4:3 or 3:2. Disable night mode, automatic HDR and automatic long-exposure stacking.
- For the baseline, capture eight consecutive 0.5 s frames at each of ISO 800, 1600 and 3200. Also retain single exposures.
- Collect at least six sets in each combination of urban/suburban skies and Moon present/absent.
- Cover east, south, west, north and high altitude. Avoid severe lens flare.
- Use ASTAP W08 or astrometry.net for reference RA, Dec, rotation, field of view and residuals. Record the solver and version.

## Metadata format

Store a JSON file with each set of frames in controlled storage.

```json
{
  "sample_id": "phoneA_20260812_001",
  "device": "manufacturer/model",
  "camera_id": "0",
  "equivalent_focal_length_mm": 24.0,
  "frame_size": [2048, 1536],
  "pixel_format": "MONO16",
  "exposure_seconds": 0.5,
  "iso": 1600,
  "burst_frame_count": 8,
  "utc_mid_exposure": "2026-08-12T14:00:00.000Z",
  "site": { "latitude_deg": 0.0, "longitude_deg": 0.0 },
  "imu_alt_deg": 0.0,
  "imu_az_deg": 0.0,
  "reference_solver": "ASTAP W08",
  "reference_ra_deg": 0.0,
  "reference_dec_deg": 0.0,
  "reference_rotation_deg": 0.0,
  "reference_fov_width_deg": 0.0,
  "reference_fov_height_deg": 0.0
}
```

## Regression record

After P2/P3, record single-frame and stacked star counts, background sigma, local candidate count, matched stars, residual, final center error and any failure reason for each sample. A false candidate counts as a safe failure only if the solver rejects it.
