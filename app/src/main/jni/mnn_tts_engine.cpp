#include "mnn_tts_engine.h"

#include <algorithm>
#include <cctype>
#include <cmath>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <sstream>

#include <MNN/Tensor.hpp>

namespace ruvoice {

namespace {

bool readFileText(const std::string& path, std::string& out) {
    std::ifstream ifs(path, std::ios::binary);
    if (!ifs) return false;
    std::ostringstream oss;
    oss << ifs.rdbuf();
    out = oss.str();
    return true;
}

bool extractJsonInt(const std::string& json, const std::string& key, int& val) {
    std::string pat = "\"" + key + "\"";
    size_t p = json.find(pat);
    if (p == std::string::npos) return false;
    p = json.find(':', p + pat.size());
    if (p == std::string::npos) return false;
    ++p;
    while (p < json.size() && std::isspace(static_cast<unsigned char>(json[p]))) ++p;
    char* endp = nullptr;
    long v = std::strtol(json.c_str() + p, &endp, 10);
    if (endp == json.c_str() + p) return false;
    val = static_cast<int>(v);
    return true;
}

bool extractJsonFloatArray(const std::string& json, const std::string& key, std::vector<float>& out) {
    out.clear();
    std::string pat = "\"" + key + "\"";
    size_t p = json.find(pat);
    if (p == std::string::npos) return false;
    p = json.find('[', p + pat.size());
    if (p == std::string::npos) return false;
    size_t q = json.find(']', p);
    if (q == std::string::npos) return false;
    const char* cur = json.c_str() + p + 1;
    const char* stop = json.c_str() + q;
    while (cur < stop) {
        while (cur < stop && (*cur == ',' || std::isspace(static_cast<unsigned char>(*cur)))) ++cur;
        if (cur >= stop) break;
        char* endp = nullptr;
        float v = std::strtof(cur, &endp);
        if (endp == cur) break;
        out.push_back(v);
        cur = endp;
    }
    return !out.empty();
}

void copyIntInput(MNN::Tensor* t, const int32_t* data, size_t count) {
    MNN::Tensor host(t, t->getDimensionType());
    std::memcpy(host.host<int32_t>(), data, count * sizeof(int32_t));
    t->copyFromHostTensor(&host);
}

void copyFloatInput(MNN::Tensor* t, const float* data, size_t count) {
    MNN::Tensor host(t, t->getDimensionType());
    std::memcpy(host.host<float>(), data, count * sizeof(float));
    t->copyFromHostTensor(&host);
}

std::vector<float> readFloatOutput(MNN::Tensor* t, std::vector<int>* out_shape = nullptr) {
    MNN::Tensor host(t, t->getDimensionType());
    t->copyToHostTensor(&host);
    if (out_shape) {
        *out_shape = t->shape();
    }
    int total = host.elementSize();
    std::vector<float> buf(static_cast<size_t>(total));
    std::memcpy(buf.data(), host.host<float>(), static_cast<size_t>(total) * sizeof(float));
    return buf;
}

std::vector<float> postprocessDurations(const std::vector<float>& dur_log,
                                        float speech_rate,
                                        const int32_t* type_ids,
                                        int seq_len) {
    const bool emph = seq_len > 0 && type_ids[0] >= 6;
    const float cap = emph ? 20.0f : 5.0f;
    const float rate = std::max(0.25f, std::min(4.0f, speech_rate));

    std::vector<float> dur(static_cast<size_t>(seq_len), 0.0f);
    for (int i = 0; i < seq_len; ++i) {
        float v = std::exp(dur_log[static_cast<size_t>(i)]) - 1.0f;
        if (v < 0.0f) v = 0.0f;
        v = std::round(v);
        dur[static_cast<size_t>(i)] = v;
    }
    if (seq_len > 0) {
        dur[0] = std::min(dur[0], cap);
    }
    for (int i = 0; i < seq_len; ++i) {
        dur[static_cast<size_t>(i)] = std::round(dur[static_cast<size_t>(i)] / rate);
    }
    if (seq_len > 0) {
        dur[0] = std::min(dur[0], cap);
    }
    if (emph) {
        int limit = std::min(5, seq_len - 1);
        for (int i = 1; i < limit; ++i) {
            dur[static_cast<size_t>(i)] = std::max(dur[static_cast<size_t>(i)], 5.0f);
        }
    }
    if (seq_len >= 1) dur[static_cast<size_t>(seq_len - 1)] = std::min(dur[static_cast<size_t>(seq_len - 1)], 7.0f);
    if (seq_len >= 2) dur[static_cast<size_t>(seq_len - 2)] = 13.0f;
    if (seq_len >= 3) dur[static_cast<size_t>(seq_len - 3)] = std::min(dur[static_cast<size_t>(seq_len - 3)], 13.0f);
    return dur;
}

}  // namespace

MnnTtsEngine::~MnnTtsEngine() {
    unload();
}

bool MnnTtsEngine::loadMetaJson(const std::string& path, ModelMeta& meta, std::string& out_error) {
    std::string text;
    if (!readFileText(path, text)) {
        out_error = "Cannot read model_meta.json at " + path;
        return false;
    }
    if (!extractJsonInt(text, "sample_rate", meta.sample_rate)) meta.sample_rate = 48000;
    if (!extractJsonInt(text, "n_fft", meta.n_fft)) meta.n_fft = 2400;
    if (!extractJsonInt(text, "hop_length", meta.hop_length)) meta.hop_length = 600;
    if (!extractJsonFloatArray(text, "mean_std_coef", meta.mean_std_coef)) {
        out_error = "Missing mean_std_coef in model_meta.json";
        return false;
    }
    if (!extractJsonFloatArray(text, "istft_window", meta.istft_window) ||
        static_cast<int>(meta.istft_window.size()) != meta.n_fft) {
        out_error = "Invalid or missing istft_window in model_meta.json";
        return false;
    }
    return true;
}

bool MnnTtsEngine::loadNet(const std::string& path, Net& net, std::string& out_error) {
    net.reset();
    std::unique_ptr<MNN::Interpreter> interp(MNN::Interpreter::createFromFile(path.c_str()));
    if (!interp) {
        out_error = "MNN failed to load model file: " + path;
        return false;
    }
    MNN::ScheduleConfig cfg;
    cfg.type = MNN_FORWARD_CPU;
    cfg.numThread = num_threads_;
    MNN::BackendConfig bcfg;
    bcfg.precision = MNN::BackendConfig::Precision_Normal;
    bcfg.power = MNN::BackendConfig::Power_Normal;
    bcfg.memory = MNN::BackendConfig::Memory_Low;
    cfg.backendConfig = &bcfg;

    MNN::Session* sess = interp->createSession(cfg);
    if (!sess) {
        out_error = "MNN failed to create CPU session for: " + path;
        return false;
    }
    net.interp = std::move(interp);
    net.session = sess;
    return true;
}

bool MnnTtsEngine::load(const std::string& model_dir, int num_threads, std::string& out_error) {
    std::lock_guard<std::mutex> lock(mutex_);
    unload();
    try {
        num_threads_ = std::max(1, std::min(4, num_threads));
        model_dir_ = model_dir;
        if (!loadMetaJson(model_dir + "/model_meta.json", meta_, out_error)) {
            return false;
        }
        istft_.reset(new IstftProcessor(meta_.n_fft, meta_.hop_length, meta_.istft_window));

        if (!loadNet(model_dir + "/dur_predictor.mnn", dur_net_, out_error)) { unload(); return false; }
        if (!loadNet(model_dir + "/pitch_predictor.mnn", pitch_net_, out_error)) { unload(); return false; }
        if (!loadNet(model_dir + "/acoustic_enc.mnn", enc_net_, out_error)) { unload(); return false; }
        if (!loadNet(model_dir + "/acoustic_dec.mnn", dec_net_, out_error)) { unload(); return false; }
        if (!loadNet(model_dir + "/vocoder.mnn", voc_net_, out_error)) { unload(); return false; }

        loaded_ = true;
        return true;
    } catch (const std::bad_alloc&) {
        unload();
        out_error = "Out of memory loading MNN model";
        return false;
    } catch (const std::exception& e) {
        unload();
        out_error = std::string("Exception loading MNN model: ") + e.what();
        return false;
    }
}

void MnnTtsEngine::unload() {
    dur_net_.reset();
    pitch_net_.reset();
    enc_net_.reset();
    dec_net_.reset();
    voc_net_.reset();
    istft_.reset();
    loaded_ = false;
}

bool MnnTtsEngine::isLoaded() const {
    return loaded_;
}

void MnnTtsEngine::cancel() {
    cancelled_.store(true);
}

void MnnTtsEngine::resetCancel() {
    cancelled_.store(false);
}

bool MnnTtsEngine::synthesize(const int32_t* token_ids,
                              const int32_t* type_ids,
                              const int32_t* focus_mask,
                              int seq_len,
                              int speaker_id,
                              float speech_rate,
                              float pitch_scale,
                              std::vector<int16_t>& out_pcm,
                              std::string& out_error) {
    std::lock_guard<std::mutex> lock(mutex_);
    out_pcm.clear();
    if (!loaded_) {
        out_error = "Model is not loaded";
        return false;
    }
    if (seq_len <= 0 || !token_ids || !type_ids || !focus_mask) {
        out_error = "Invalid synthesis input";
        return false;
    }

    try {
        if (cancelled_.load()) { out_error = "Cancelled"; return false; }

        std::vector<float> mask_f(static_cast<size_t>(seq_len));
        std::vector<int32_t> base_type_ids(static_cast<size_t>(seq_len));
        std::vector<float> pitch_coefs(static_cast<size_t>(seq_len), pitch_scale);
        for (int i = 0; i < seq_len; ++i) {
            mask_f[static_cast<size_t>(i)] = (token_ids[i] == 0) ? 1.0f : 0.0f;
            base_type_ids[static_cast<size_t>(i)] = type_ids[i] % 6;
        }
        int32_t spk_arr[1] = {speaker_id};

        // 1. Duration predictor
        {
            auto ins = dur_net_.interp->getSessionInputAll(dur_net_.session);
            dur_net_.interp->resizeTensor(ins["text"], {1, seq_len});
            dur_net_.interp->resizeTensor(ins["speaker_ids"], {1});
            dur_net_.interp->resizeTensor(ins["mask_f"], {1, seq_len});
            dur_net_.interp->resizeTensor(ins["type_ids"], {1, seq_len});
            dur_net_.interp->resizeTensor(ins["focus_mask"], {1, seq_len});
            dur_net_.interp->resizeSession(dur_net_.session);
            ins = dur_net_.interp->getSessionInputAll(dur_net_.session);
            copyIntInput(ins["text"], token_ids, static_cast<size_t>(seq_len));
            copyIntInput(ins["speaker_ids"], spk_arr, 1);
            copyFloatInput(ins["mask_f"], mask_f.data(), static_cast<size_t>(seq_len));
            copyIntInput(ins["type_ids"], type_ids, static_cast<size_t>(seq_len));
            copyIntInput(ins["focus_mask"], focus_mask, static_cast<size_t>(seq_len));
            dur_net_.interp->runSession(dur_net_.session);
        }
        auto dur_outs = dur_net_.interp->getSessionOutputAll(dur_net_.session);
        std::vector<float> dur_log = readFloatOutput(dur_outs["dur_log"]);
        std::vector<float> dur = postprocessDurations(dur_log, speech_rate, type_ids, seq_len);

        if (cancelled_.load()) { out_error = "Cancelled"; return false; }

        // 2. Pitch predictor
        {
            auto ins = pitch_net_.interp->getSessionInputAll(pitch_net_.session);
            pitch_net_.interp->resizeTensor(ins["text"], {1, seq_len});
            pitch_net_.interp->resizeTensor(ins["speaker_ids"], {1});
            pitch_net_.interp->resizeTensor(ins["mask_f"], {1, seq_len});
            pitch_net_.interp->resizeTensor(ins["type_ids"], {1, seq_len});
            pitch_net_.interp->resizeTensor(ins["focus_mask"], {1, seq_len});
            pitch_net_.interp->resizeSession(pitch_net_.session);
            ins = pitch_net_.interp->getSessionInputAll(pitch_net_.session);
            copyIntInput(ins["text"], token_ids, static_cast<size_t>(seq_len));
            copyIntInput(ins["speaker_ids"], spk_arr, 1);
            copyFloatInput(ins["mask_f"], mask_f.data(), static_cast<size_t>(seq_len));
            copyIntInput(ins["type_ids"], base_type_ids.data(), static_cast<size_t>(seq_len));
            copyIntInput(ins["focus_mask"], focus_mask, static_cast<size_t>(seq_len));
            pitch_net_.interp->runSession(pitch_net_.session);
        }
        auto pitch_outs = pitch_net_.interp->getSessionOutputAll(pitch_net_.session);
        std::vector<float> gt_pitch = readFloatOutput(pitch_outs["pitch"]);

        if (cancelled_.load()) { out_error = "Cancelled"; return false; }

        // 3. Acoustic Encoder
        {
            auto ins = enc_net_.interp->getSessionInputAll(enc_net_.session);
            enc_net_.interp->resizeTensor(ins["sequence"], {1, seq_len});
            enc_net_.interp->resizeTensor(ins["speaker_ids"], {1});
            enc_net_.interp->resizeTensor(ins["gt_pitch"], {1, 1, seq_len});
            enc_net_.interp->resizeTensor(ins["pitch_coefs"], {1, seq_len});
            enc_net_.interp->resizeSession(enc_net_.session);
            ins = enc_net_.interp->getSessionInputAll(enc_net_.session);
            copyIntInput(ins["sequence"], token_ids, static_cast<size_t>(seq_len));
            copyIntInput(ins["speaker_ids"], spk_arr, 1);
            copyFloatInput(ins["gt_pitch"], gt_pitch.data(), static_cast<size_t>(seq_len));
            copyFloatInput(ins["pitch_coefs"], pitch_coefs.data(), static_cast<size_t>(seq_len));
            enc_net_.interp->runSession(enc_net_.session);
        }
        auto enc_outs = enc_net_.interp->getSessionOutputAll(enc_net_.session);
        std::vector<int> enc_shape;
        std::vector<float> hidden = readFloatOutput(enc_outs["hidden"], &enc_shape);
        const int hidden_dim = (enc_shape.size() == 3) ? enc_shape[2] : 128;

        // 4. Length Regulator (C++ frame expansion)
        int total_frames = 0;
        std::vector<int> reps(static_cast<size_t>(seq_len), 0);
        for (int i = 0; i < seq_len; ++i) {
            int r = static_cast<int>(dur[static_cast<size_t>(i)] + 0.5f);
            if (r < 0) r = 0;
            reps[static_cast<size_t>(i)] = r;
            total_frames += r;
        }
        if (total_frames <= 0) {
            out_error = "Zero total mel frames predicted";
            return false;
        }
        // Guard against runaway memory on 1 GB RAM devices (max ~120s per segment)
        if (total_frames > 10000) {
            total_frames = 10000;
        }
        std::vector<float> expanded(static_cast<size_t>(total_frames) * static_cast<size_t>(hidden_dim));
        int f_idx = 0;
        for (int i = 0; i < seq_len && f_idx < total_frames; ++i) {
            const float* src_row = hidden.data() + static_cast<size_t>(i) * static_cast<size_t>(hidden_dim);
            for (int r = 0; r < reps[static_cast<size_t>(i)] && f_idx < total_frames; ++r) {
                std::memcpy(expanded.data() + static_cast<size_t>(f_idx) * static_cast<size_t>(hidden_dim),
                            src_row, static_cast<size_t>(hidden_dim) * sizeof(float));
                ++f_idx;
            }
        }
        hidden.clear();
        hidden.shrink_to_fit();

        if (cancelled_.load()) { out_error = "Cancelled"; return false; }

        // 5. Acoustic Decoder
        {
            auto ins = dec_net_.interp->getSessionInputAll(dec_net_.session);
            dec_net_.interp->resizeTensor(ins["expanded"], {1, total_frames, hidden_dim});
            dec_net_.interp->resizeSession(dec_net_.session);
            ins = dec_net_.interp->getSessionInputAll(dec_net_.session);
            copyFloatInput(ins["expanded"], expanded.data(), expanded.size());
            dec_net_.interp->runSession(dec_net_.session);
        }
        expanded.clear();
        expanded.shrink_to_fit();

        auto dec_outs = dec_net_.interp->getSessionOutputAll(dec_net_.session);
        std::vector<int> mel_shape;
        std::vector<float> mel = readFloatOutput(dec_outs["mel"], &mel_shape);
        const int mel_dim = (mel_shape.size() == 3) ? mel_shape[1] : 192;
        const int n_mel_frames = (mel_shape.size() == 3) ? mel_shape[2] : total_frames;

        if (cancelled_.load()) { out_error = "Cancelled"; return false; }

        // 6. Vocoder
        {
            auto ins = voc_net_.interp->getSessionInputAll(voc_net_.session);
            voc_net_.interp->resizeTensor(ins["mel"], {1, mel_dim, n_mel_frames});
            voc_net_.interp->resizeSession(voc_net_.session);
            ins = voc_net_.interp->getSessionInputAll(voc_net_.session);
            copyFloatInput(ins["mel"], mel.data(), mel.size());
            voc_net_.interp->runSession(voc_net_.session);
        }
        mel.clear();
        mel.shrink_to_fit();

        auto voc_outs = voc_net_.interp->getSessionOutputAll(voc_net_.session);
        std::vector<float> spec_r = readFloatOutput(voc_outs["spec_r"]);
        std::vector<float> spec_i = readFloatOutput(voc_outs["spec_i"]);

        if (cancelled_.load()) { out_error = "Cancelled"; return false; }

        // 7. Exact C++ iSTFT -> 16-bit PCM
        std::vector<float> audio_f;
        istft_->process(spec_r.data(), spec_i.data(), n_mel_frames, audio_f);
        out_pcm.resize(audio_f.size());
        for (size_t i = 0; i < audio_f.size(); ++i) {
            float s = audio_f[i];
            if (s > 1.0f) s = 1.0f;
            if (s < -1.0f) s = -1.0f;
            out_pcm[i] = static_cast<int16_t>(s * 32767.0f);
        }
        return true;
    } catch (const std::bad_alloc&) {
        out_error = "Out of memory during synthesis";
        return false;
    } catch (const std::exception& e) {
        out_error = std::string("Synthesis error: ") + e.what();
        return false;
    }
}

bool MnnTtsEngine::probe(std::string& out_error) {
    // Minimal 4-token probe: "|", "а", ".", "~" -> ids [2, 11, 7, 1]
    const int32_t tok[4] = {2, 11, 7, 1};
    const int32_t typ[4] = {0, 0, 0, 0};
    const int32_t foc[4] = {0, 0, 0, 0};
    std::vector<int16_t> pcm;
    resetCancel();
    if (!synthesize(tok, typ, foc, 4, 0, 1.0f, 1.0f, pcm, out_error)) {
        return false;
    }
    if (pcm.empty()) {
        out_error = "Probe synthesis produced empty PCM";
        return false;
    }
    return true;
}

std::string MnnTtsEngine::runtimeInfo() const {
    std::ostringstream oss;
    oss << "Alibaba MNN " << MNN::getVersion() << " (CPU, threads=" << num_threads_
        << ", loaded=" << (loaded_ ? "true" : "false") << ", sr=" << meta_.sample_rate << ")";
    return oss.str();
}

}  // namespace ruvoice
