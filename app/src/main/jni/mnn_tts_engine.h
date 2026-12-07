#pragma once

#include <atomic>
#include <cstdint>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include <MNN/Interpreter.hpp>
#include "istft.h"

namespace ruvoice {

struct ModelMeta {
    int sample_rate = 48000;
    int n_fft = 2400;
    int hop_length = 600;
    std::vector<float> mean_std_coef;
    std::vector<float> istft_window;
};

class MnnTtsEngine {
public:
    MnnTtsEngine() = default;
    ~MnnTtsEngine();

    MnnTtsEngine(const MnnTtsEngine&) = delete;
    MnnTtsEngine& operator=(const MnnTtsEngine&) = delete;

    bool load(const std::string& model_dir, int num_threads, std::string& out_error);
    void unload();
    bool isLoaded() const;

    void cancel();
    void resetCancel();

    bool synthesize(const int32_t* token_ids,
                    const int32_t* type_ids,
                    const int32_t* focus_mask,
                    int seq_len,
                    int speaker_id,
                    float speech_rate,
                    float pitch_scale,
                    std::vector<int16_t>& out_pcm,
                    std::string& out_error);

    bool probe(std::string& out_error);

    int sampleRate() const { return meta_.sample_rate; }
    std::string runtimeInfo() const;

private:
    struct Net {
        std::unique_ptr<MNN::Interpreter> interp;
        MNN::Session* session = nullptr;

        void reset() {
            if (interp && session) {
                interp->releaseSession(session);
            }
            session = nullptr;
            interp.reset();
        }
        ~Net() { reset(); }
    };

    mutable std::mutex mutex_;
    std::atomic<bool> cancelled_{false};
    bool loaded_ = false;
    int num_threads_ = 2;
    std::string model_dir_;
    ModelMeta meta_;
    std::unique_ptr<IstftProcessor> istft_;

    Net dur_net_;
    Net pitch_net_;
    Net enc_net_;
    Net dec_net_;
    Net voc_net_;

    static bool loadMetaJson(const std::string& path, ModelMeta& meta, std::string& out_error);
    bool loadNet(const std::string& path, Net& net, std::string& out_error);
};

}  // namespace ruvoice
