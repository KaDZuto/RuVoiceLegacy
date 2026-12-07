#pragma once

#include <cstddef>
#include <vector>

namespace ruvoice {

/**
 * Exact Inverse Short-Time Fourier Transform matching PyTorch/Vocos ISTFTHead
 * with padding="same" (n_fft=2400, hop_length=600, win_length=2400).
 *
 * Uses a mixed-radix Cooley-Tukey IFFT (factors 2, 3, 5) in double precision
 * so arbitrary composite n_fft (such as 2400 = 2^5 * 3 * 5^2) executes in O(N log N)
 * with < 1e-6 numerical difference against NumPy/PyTorch.
 */
class IstftProcessor {
public:
    IstftProcessor(int n_fft, int hop_length, const std::vector<float>& window);

    /**
     * Synthesizes 16-bit PCM or float32 waveform from complex spectrum slices.
     * @param spec_r shape [n_bins * n_frames], row-major (bin-major: bin * n_frames + t)
     * @param spec_i shape [n_bins * n_frames], row-major (bin-major: bin * n_frames + t)
     * @param n_frames number of time frames T_mel
     * @param out_pcm output float32 samples in [-1, 1] (clipped at callers discretion)
     */
    void process(const float* spec_r, const float* spec_i, int n_frames, std::vector<float>& out_audio) const;

    int n_fft() const { return n_fft_; }
    int n_bins() const { return n_fft_ / 2 + 1; }
    int hop_length() const { return hop_length_; }

private:
    int n_fft_;
    int hop_length_;
    std::vector<double> window_;
    std::vector<double> window_sq_;
    std::vector<int> radices_;

    void factorize(int n);
    void ifft_mixed_radix(const double* in_re, const double* in_im, double* out_re,
                          std::vector<double>& work_re, std::vector<double>& work_im,
                          std::vector<double>& tmp_re, std::vector<double>& tmp_im) const;
};

}  // namespace ruvoice
