# PHD2 外部参考仓库

PHD2 与 Eigen 源码不进入 Indigo Observatory 的当前文件树。生产实现位于
`app/src/main/rust/phd2_guiding`，外部源码只用于算法追溯、数值比较和许可核验。

## 固定参考

| 项目 | 固定版本 | 来源 |
|---|---|---|
| PHD2 | `70e9fd178b3122b6553646c60f462cb09335dcc5` | <https://github.com/OpenPHDGuiding/phd2> |
| Eigen | `3.4.0` | <https://gitlab.com/libeigen/eigen/-/archive/3.4.0/eigen-3.4.0.tar.gz> |

Eigen 归档 SHA-256 为
`8586084f71f9bde545ee7fa6d00288b264a2b7ac3607b974e54d13e7162c1c72`。
Rust 生产实现不依赖 Eigen。

## 建立外部工作区

外部仓库应放在 Indigo Observatory 工作区之外。以下示例使用
`D:\Unity\phd2-reference`。

```powershell
git clone https://github.com/OpenPHDGuiding/phd2.git D:\Unity\phd2-reference
git -C D:\Unity\phd2-reference checkout --detach 70e9fd178b3122b6553646c60f462cb09335dcc5
git -C D:\Unity\phd2-reference apply --check --ignore-whitespace E:\Unity\IndigoObservatory\patches\phd2-reference.patch
git -C D:\Unity\phd2-reference apply --ignore-whitespace E:\Unity\IndigoObservatory\patches\phd2-reference.patch
```

`patches/phd2-reference.patch` 只加入可注入单调时钟和严格主机编译器所需的声明。
它不改变 PHD2 的 Gaussian process、核函数、FFT、周期估计或 Z-filter 数值计算。
补丁文件固定使用 LF；Windows 检出 PHD2 时部分文件使用 CRLF，因此 `git apply`
需要 `--ignore-whitespace`。

## 参考文件

PHD2 文件位于外部仓库的以下路径。

- `contributions/MPI_IS_gaussian_process/src/`
- `contributions/MPI_IS_gaussian_process/tools/`
- `src/circbuf.h`
- `src/zfilterfactory.cpp`
- `src/zfilterfactory.h`

冻结数值 fixture、来源哈希和容差继续保存在
`app/src/test/resources/guide/`。这些 fixture 属于测试数据，不需要外部仓库即可运行。

## 许可

APK 和当前源码树继续携带 `app/src/main/assets/THIRD_PARTY_PHD2.txt`。
该文件包含 PHD2 的 BSD 声明、本应用参考过的上游文件声明，以及 Eigen 的 MPL-2.0
和第三方 BSD 声明。

PHD2 与 Eigen 源码不得重新加入 `app/src/main/cpp`。更新外部参考版本时，应单独记录
上游提交、补丁适用性和 Rust 数值回归结果。
