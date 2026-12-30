# PHD2 external reference

[简体中文](../PHD2_EXTERNAL_REFERENCE.md) | **English** · [Documentation](INDEX.md)

Keep PHD2 and Eigen sources outside the Indigo Observatory tree. The production implementation lives in `app/src/main/rust/phd2_guiding`. The external checkout serves algorithm traceability, numerical comparisons and license review.

## Pinned references

| Project | Revision | Source |
|---|---|---|
| PHD2 | `70e9fd178b3122b6553646c60f462cb09335dcc5` | <https://github.com/OpenPHDGuiding/phd2> |
| Eigen | `3.4.0` | <https://gitlab.com/libeigen/eigen/-/archive/3.4.0/eigen-3.4.0.tar.gz> |

The Eigen archive SHA-256 is `8586084f71f9bde545ee7fa6d00288b264a2b7ac3607b974e54d13e7162c1c72`. Production Rust code has no Eigen dependency.

## Set up the external checkout

Use a location outside the Indigo Observatory workspace, such as `D:\Unity\phd2-reference`.

```powershell
git clone https://github.com/OpenPHDGuiding/phd2.git D:\Unity\phd2-reference
git -C D:\Unity\phd2-reference checkout --detach 70e9fd178b3122b6553646c60f462cb09335dcc5
git -C D:\Unity\phd2-reference apply --check --ignore-whitespace E:\Unity\IndigoObservatory\patches\phd2-reference.patch
git -C D:\Unity\phd2-reference apply --ignore-whitespace E:\Unity\IndigoObservatory\patches\phd2-reference.patch
```

`patches/phd2-reference.patch` adds an injectable monotonic clock and declarations required by strict host compilers. It leaves the Gaussian process, kernel functions, FFT, period estimation and Z-filter calculations unchanged. The patch uses LF. Some files in a Windows checkout of PHD2 use CRLF, so `git apply` needs `--ignore-whitespace`.

## Reference files

The following paths are relative to the external checkout.

- `contributions/MPI_IS_gaussian_process/src/`
- `contributions/MPI_IS_gaussian_process/tools/`
- `src/circbuf.h`
- `src/zfilterfactory.cpp`
- `src/zfilterfactory.h`

Frozen numerical fixtures, source hashes and tolerances stay in `app/src/test/resources/guide/`. Tests using these fixtures run without the external checkout.

## Licensing

The APK and source tree retain `app/src/main/assets/THIRD_PARTY_PHD2.txt`, including the PHD2 BSD notice, notices for upstream files used as references, Eigen’s MPL-2.0 notice and third-party BSD notices.

Keep PHD2 and Eigen sources out of `app/src/main/cpp`. When updating an external reference, record its upstream commit, patch applicability and Rust numerical regression results separately.
