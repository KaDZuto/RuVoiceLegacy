#include "istft.h"

#include <algorithm>
#include <cmath>
#include <stdexcept>

namespace ruvoice {

namespace {
constexpr double kTwoPi = 6.283185307179586476925286766559;
}

IstftProcessor::IstftProcessor(int n_fft, int hop_length, const std::vector<float>& window)
    : n_fft_(n_fft), hop_length_(hop_length) {
    if (n_fft <= 0 || hop_length <= 0 || static_cast<int>(window.size()) != n_fft) {
        throw std::invalid_argument("Invalid ISTFT configuration");
    }
    window_.resize(n_fft_);
    window_sq_.resize(n_fft_);
    for (int i = 0; i < n_fft_; ++i) {
        double w = static_cast<double>(window[i]);
        window_[i] = w;
        window_sq_[i] = w * w;
    }
    factorize(n_fft_);
}

void IstftProcessor::factorize(int n) {
    radices_.clear();
    int rem = n;
    for (int p : {4, 2, 3, 5}) {
        while (rem % p == 0) {
            radices_.push_back(p);
            rem /= p;
        }
    }
    int f = 7;
    while (rem > 1) {
        while (rem % f == 0) {
            radices_.push_back(f);
            rem /= f;
        }
        f += 2;
    }
}

void IstftProcessor::ifft_mixed_radix(const double* in_re, const double* in_im, double* out_re,
                                      std::vector<double>& work_re, std::vector<double>& work_im,
                                      std::vector<double>& tmp_re, std::vector<double>& tmp_im) const {
    const int n = n_fft_;
    for (int i = 0; i < n; ++i) {
        work_re[i] = in_re[i];
        work_im[i] = in_im[i];
    }

    // Stockham DIT mixed-radix IDFT:
    // X_out[k] = (1/N) * sum_{j=0}^{n-1} X_in[j] * exp(+i * 2*pi*j*k / n)
    double* cur_re = work_re.data();
    double* cur_im = work_im.data();
    double* nxt_re = tmp_re.data();
    double* nxt_im = tmp_im.data();

    int n1 = 1;
    for (int r : radices_) {
        const int n2 = n / (r * n1);
        const double stage_ang = kTwoPi / static_cast<double>(r * n1);

        if (r == 2) {
            for (int k1 = 0; k1 < n1; ++k1) {
                double ang = stage_ang * k1;
                double w_re = std::cos(ang);
                double w_im = std::sin(ang);
                for (int k2 = 0; k2 < n2; ++k2) {
                    int i0 = k2 * n1 + k1;
                    int i1 = (n2 + k2) * n1 + k1;
                    double a0_re = cur_re[i0], a0_im = cur_im[i0];
                    double r1 = cur_re[i1], m1 = cur_im[i1];
                    double a1_re = r1 * w_re - m1 * w_im;
                    double a1_im = r1 * w_im + m1 * w_re;
                    int o0 = (k2 * 2) * n1 + k1;
                    int o1 = o0 + n1;
                    nxt_re[o0] = a0_re + a1_re;
                    nxt_im[o0] = a0_im + a1_im;
                    nxt_re[o1] = a0_re - a1_re;
                    nxt_im[o1] = a0_im - a1_im;
                }
            }
        } else if (r == 4) {
            for (int k1 = 0; k1 < n1; ++k1) {
                double ang1 = stage_ang * k1;
                double w1_re = std::cos(ang1), w1_im = std::sin(ang1);
                double w2_re = w1_re * w1_re - w1_im * w1_im;
                double w2_im = 2.0 * w1_re * w1_im;
                double w3_re = w2_re * w1_re - w2_im * w1_im;
                double w3_im = w2_re * w1_im + w2_im * w1_re;
                for (int k2 = 0; k2 < n2; ++k2) {
                    int i0 = k2 * n1 + k1;
                    int i1 = (n2 + k2) * n1 + k1;
                    int i2 = (2 * n2 + k2) * n1 + k1;
                    int i3 = (3 * n2 + k2) * n1 + k1;
                    double a0_re = cur_re[i0], a0_im = cur_im[i0];
                    double a1_re = cur_re[i1] * w1_re - cur_im[i1] * w1_im;
                    double a1_im = cur_re[i1] * w1_im + cur_im[i1] * w1_re;
                    double a2_re = cur_re[i2] * w2_re - cur_im[i2] * w2_im;
                    double a2_im = cur_re[i2] * w2_im + cur_im[i2] * w2_re;
                    double a3_re = cur_re[i3] * w3_re - cur_im[i3] * w3_im;
                    double a3_im = cur_re[i3] * w3_im + cur_im[i3] * w3_re;

                    double t0_re = a0_re + a2_re, t0_im = a0_im + a2_im;
                    double t1_re = a0_re - a2_re, t1_im = a0_im - a2_im;
                    double t2_re = a1_re + a3_re, t2_im = a1_im + a3_im;
                    double t3_re = a1_re - a3_re, t3_im = a1_im - a3_im;
                    // +i * t3 = (-t3_im, +t3_re)
                    int o0 = (k2 * 4) * n1 + k1;
                    nxt_re[o0] = t0_re + t2_re;
                    nxt_im[o0] = t0_im + t2_im;
                    nxt_re[o0 + n1] = t1_re - t3_im;
                    nxt_im[o0 + n1] = t1_im + t3_re;
                    nxt_re[o0 + 2 * n1] = t0_re - t2_re;
                    nxt_im[o0 + 2 * n1] = t0_im - t2_im;
                    nxt_re[o0 + 3 * n1] = t1_re + t3_im;
                    nxt_im[o0 + 3 * n1] = t1_im - t3_re;
                }
            }
        } else {
            // Generic r-point butterfly (r=3, 5, ...)
            const double dft_ang = kTwoPi / static_cast<double>(r);
            std::vector<double> cr(r * r), ci(r * r);
            for (int q = 0; q < r; ++q) {
                for (int p = 0; p < r; ++p) {
                    cr[q * r + p] = std::cos(dft_ang * p * q);
                    ci[q * r + p] = std::sin(dft_ang * p * q);
                }
            }
            std::vector<double> ar(r), ai(r);
            for (int k1 = 0; k1 < n1; ++k1) {
                std::vector<double> wr(r), wi(r);
                for (int p = 0; p < r; ++p) {
                    double ang = stage_ang * p * k1;
                    wr[p] = std::cos(ang);
                    wi[p] = std::sin(ang);
                }
                for (int k2 = 0; k2 < n2; ++k2) {
                    for (int p = 0; p < r; ++p) {
                        int idx = (p * n2 + k2) * n1 + k1;
                        double xr = cur_re[idx], xi = cur_im[idx];
                        ar[p] = xr * wr[p] - xi * wi[p];
                        ai[p] = xr * wi[p] + xi * wr[p];
                    }
                    int o_base = (k2 * r) * n1 + k1;
                    for (int q = 0; q < r; ++q) {
                        double sr = 0.0, si = 0.0;
                        for (int p = 0; p < r; ++p) {
                            double c = cr[q * r + p], s = ci[q * r + p];
                            sr += ar[p] * c - ai[p] * s;
                            si += ar[p] * s + ai[p] * c;
                        }
                        nxt_re[o_base + q * n1] = sr;
                        nxt_im[o_base + q * n1] = si;
                    }
                }
            }
        }

        std::swap(cur_re, nxt_re);
        std::swap(cur_im, nxt_im);
        n1 *= r;
    }

    const double inv_n = 1.0 / static_cast<double>(n);
    for (int i = 0; i < n; ++i) {
        out_re[i] = cur_re[i] * inv_n;
    }
}

void IstftProcessor::process(const float* spec_r, const float* spec_i, int n_frames,
                             std::vector<float>& out_audio) const {
    if (n_frames <= 0) {
        out_audio.clear();
        return;
    }
    const int bins = n_bins();
    const int out_full_len = (n_frames - 1) * hop_length_ + n_fft_;
    std::vector<double> acc(out_full_len, 0.0);
    std::vector<double> env(out_full_len, 0.0);

    std::vector<double> full_re(n_fft_, 0.0);
    std::vector<double> full_im(n_fft_, 0.0);
    std::vector<double> frame_time(n_fft_, 0.0);
    std::vector<double> work_re(n_fft_), work_im(n_fft_), tmp_re(n_fft_), tmp_im(n_fft_);

    for (int t = 0; t < n_frames; ++t) {
        full_re[0] = static_cast<double>(spec_r[t]);
        full_im[0] = static_cast<double>(spec_i[t]);
        for (int b = 1; b < bins - 1; ++b) {
            double r = static_cast<double>(spec_r[b * n_frames + t]);
            double im = static_cast<double>(spec_i[b * n_frames + t]);
            full_re[b] = r;
            full_im[b] = im;
            full_re[n_fft_ - b] = r;
            full_im[n_fft_ - b] = -im;
        }
        if (n_fft_ % 2 == 0) {
            int nyq = bins - 1;
            full_re[nyq] = static_cast<double>(spec_r[nyq * n_frames + t]);
            full_im[nyq] = static_cast<double>(spec_i[nyq * n_frames + t]);
        }

        ifft_mixed_radix(full_re.data(), full_im.data(), frame_time.data(),
                         work_re, work_im, tmp_re, tmp_im);

        const int offset = t * hop_length_;
        for (int i = 0; i < n_fft_; ++i) {
            acc[offset + i] += frame_time[i] * window_[i];
            env[offset + i] += window_sq_[i];
        }
    }

    const int pad = (n_fft_ - hop_length_) / 2;
    const int valid_len = out_full_len - 2 * pad;
    out_audio.resize(valid_len);
    for (int i = 0; i < valid_len; ++i) {
        double denom = env[pad + i];
        if (denom < 1e-11) denom = 1e-11;
        out_audio[i] = static_cast<float>(acc[pad + i] / denom);
    }
}

}  // namespace ruvoice
