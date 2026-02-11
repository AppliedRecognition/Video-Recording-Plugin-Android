#include <jni.h>
#include <android/bitmap.h>
#include <android/asset_manager.h>
#include <android/asset_manager_jni.h>
#include <android/log.h>
#include <cmath>
#include <functional>
#include <memory>
#include <array>
#include <stdexcept>
#include <string>
#include <vector>
#include <algorithm>

#include "onnxruntime/core/session/onnxruntime_cxx_api.h"

namespace {

constexpr const char *kLogTag = "FacialLandmarkDetection";
constexpr const char *kModelAssetPath = "pipnet_resnet18_10x98x32x256_wflw.onnx";
constexpr int kInputSize = 256;
constexpr int kNumLandmarks = 98;
constexpr int kGridSize = 8;
constexpr int kStride = 32;
constexpr float kMean[3] = {0.485f, 0.456f, 0.406f};
constexpr float kInvStd[3] = {1.0f / 0.229f, 1.0f / 0.224f, 1.0f / 0.225f};

Ort::Env &GetOrtEnv() {
    static Ort::Env env(ORT_LOGGING_LEVEL_WARNING, "pipnet");
    return env;
}

std::vector<uint8_t> ReadAsset(AAssetManager *assetManager, const char *assetPath) {
    AAsset *asset = AAssetManager_open(assetManager, assetPath, AASSET_MODE_BUFFER);
    if (asset == nullptr) {
        throw std::runtime_error(std::string("Failed to open asset: ") + assetPath);
    }
    const auto closeAsset = std::unique_ptr<AAsset, decltype(&AAsset_close)>(asset, AAsset_close);

    const auto length = static_cast<size_t>(AAsset_getLength(asset));
    std::vector<uint8_t> data(length);
    const int64_t readBytes = AAsset_read(asset, data.data(), length);
    if (readBytes < 0 || static_cast<size_t>(readBytes) != length) {
        throw std::runtime_error("Failed to read ONNX model bytes from asset");
    }
    return data;
}

class LandmarkDetector {
public:
    LandmarkDetector(JNIEnv *env, jobject assetManagerObject) {
        AAssetManager *assetManager = AAssetManager_fromJava(env, assetManagerObject);
        if (assetManager == nullptr) {
            throw std::runtime_error("AAssetManager_fromJava returned null");
        }
        modelBytes_ = ReadAsset(assetManager, kModelAssetPath);

        Ort::SessionOptions sessionOptions;
        sessionOptions.SetIntraOpNumThreads(1);
        sessionOptions.SetGraphOptimizationLevel(GraphOptimizationLevel::ORT_ENABLE_EXTENDED);
        session_ = std::make_unique<Ort::Session>(
                GetOrtEnv(),
                modelBytes_.data(),
                modelBytes_.size(),
                sessionOptions);

        Ort::AllocatorWithDefaultOptions allocator;
        auto inputName = session_->GetInputNameAllocated(0, allocator);
        inputName_ = inputName.get();

        const size_t outputCount = session_->GetOutputCount();
        outputNames_.reserve(outputCount);
        for (size_t i = 0; i < outputCount; ++i) {
            auto outputName = session_->GetOutputNameAllocated(i, allocator);
            outputNames_.emplace_back(outputName.get());
        }
    }

    std::vector<float> Detect(JNIEnv *env, jobject bitmap, float left, float top, float width, float height) {
        AndroidBitmapInfo info{};
        if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) {
            __android_log_print(ANDROID_LOG_ERROR, kLogTag, "AndroidBitmap_getInfo failed");
            return {};
        }
        if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 || info.width == 0 || info.height == 0) {
            __android_log_print(ANDROID_LOG_ERROR, kLogTag, "Unsupported bitmap format or empty bitmap");
            return {};
        }

        const int x0 = std::max(0, std::min(static_cast<int>(std::floor(left)), static_cast<int>(info.width) - 1));
        const int y0 = std::max(0, std::min(static_cast<int>(std::floor(top)), static_cast<int>(info.height) - 1));
        const int x1 = std::max(x0 + 1, std::min(static_cast<int>(std::ceil(left + width)), static_cast<int>(info.width)));
        const int y1 = std::max(y0 + 1, std::min(static_cast<int>(std::ceil(top + height)), static_cast<int>(info.height)));
        const int roiW = x1 - x0;
        const int roiH = y1 - y0;
        if (roiW <= 1 || roiH <= 1) {
            return {};
        }

        void *pixels = nullptr;
        if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS || pixels == nullptr) {
            __android_log_print(ANDROID_LOG_ERROR, kLogTag, "AndroidBitmap_lockPixels failed");
            return {};
        }
        const auto unlockPixels = std::unique_ptr<void, std::function<void(void *)>>(
                pixels, [&](void *) { AndroidBitmap_unlockPixels(env, bitmap); });

        std::vector<float> inputTensorValues(1 * 3 * kInputSize * kInputSize);
        const auto *base = static_cast<const uint8_t *>(pixels);

        for (int oy = 0; oy < kInputSize; ++oy) {
            const float srcY = static_cast<float>(y0) + ((static_cast<float>(oy) + 0.5f) * static_cast<float>(roiH) / kInputSize) - 0.5f;
            const int iy = std::max(0, std::min(static_cast<int>(std::round(srcY)), static_cast<int>(info.height) - 1));
            const auto *row = base + iy * info.stride;
            for (int ox = 0; ox < kInputSize; ++ox) {
                const float srcX = static_cast<float>(x0) + ((static_cast<float>(ox) + 0.5f) * static_cast<float>(roiW) / kInputSize) - 0.5f;
                const int ix = std::max(0, std::min(static_cast<int>(std::round(srcX)), static_cast<int>(info.width) - 1));
                const auto *px = row + ix * 4;

                const float r = static_cast<float>(px[0]) / 255.0f;
                const float g = static_cast<float>(px[1]) / 255.0f;
                const float b = static_cast<float>(px[2]) / 255.0f;

                const int idx = oy * kInputSize + ox;
                inputTensorValues[idx] = (r - kMean[0]) * kInvStd[0];
                inputTensorValues[kInputSize * kInputSize + idx] = (g - kMean[1]) * kInvStd[1];
                inputTensorValues[2 * kInputSize * kInputSize + idx] = (b - kMean[2]) * kInvStd[2];
            }
        }

        const std::array<int64_t, 4> inputShape{1, 3, kInputSize, kInputSize};
        Ort::MemoryInfo memoryInfo = Ort::MemoryInfo::CreateCpu(OrtArenaAllocator, OrtMemTypeDefault);
        Ort::Value inputTensor = Ort::Value::CreateTensor<float>(
                memoryInfo,
                inputTensorValues.data(),
                inputTensorValues.size(),
                inputShape.data(),
                inputShape.size());

        std::vector<const char *> outputNamePtrs;
        outputNamePtrs.reserve(outputNames_.size());
        for (const auto &name : outputNames_) {
            outputNamePtrs.push_back(name.c_str());
        }

        const char *inputNamePtr = inputName_.c_str();
        auto outputTensors = session_->Run(
                Ort::RunOptions{nullptr},
                &inputNamePtr,
                &inputTensor,
                1,
                outputNamePtrs.data(),
                outputNamePtrs.size());

        if (outputTensors.size() < 3) {
            __android_log_print(ANDROID_LOG_ERROR, kLogTag, "Unexpected number of model outputs: %zu", outputTensors.size());
            return {};
        }

        const float *cls = outputTensors[0].GetTensorData<float>();
        const float *offX = outputTensors[1].GetTensorData<float>();
        const float *offY = outputTensors[2].GetTensorData<float>();
        if (cls == nullptr || offX == nullptr || offY == nullptr) {
            __android_log_print(ANDROID_LOG_ERROR, kLogTag, "Failed to read model output tensors");
            return {};
        }

        std::vector<float> landmarks(kNumLandmarks * 2);
        constexpr int gridLen = kGridSize * kGridSize;
        for (int lm = 0; lm < kNumLandmarks; ++lm) {
            const float *clsPtr = cls + lm * gridLen;
            int maxIdx = 0;
            float maxScore = clsPtr[0];
            for (int i = 1; i < gridLen; ++i) {
                if (clsPtr[i] > maxScore) {
                    maxScore = clsPtr[i];
                    maxIdx = i;
                }
            }

            const int cx = maxIdx % kGridSize;
            const int cy = maxIdx / kGridSize;
            const float nx = std::clamp(((static_cast<float>(cx) + offX[lm * gridLen + maxIdx]) * kStride) / static_cast<float>(kInputSize), 0.0f, 1.0f);
            const float ny = std::clamp(((static_cast<float>(cy) + offY[lm * gridLen + maxIdx]) * kStride) / static_cast<float>(kInputSize), 0.0f, 1.0f);

            landmarks[2 * lm] = left + nx * width;
            landmarks[2 * lm + 1] = top + ny * height;
        }
        return landmarks;
    }

private:
    std::vector<uint8_t> modelBytes_;
    std::unique_ptr<Ort::Session> session_;
    std::string inputName_;
    std::vector<std::string> outputNames_;
};

} // namespace

extern "C"
JNIEXPORT jfloatArray JNICALL
Java_com_appliedrec_videorecordingplugin_VideoRecordingPlugin_detectFacialLandmarks(JNIEnv *env,
                                                                                    jobject thiz,
                                                                                    jlong context,
                                                                                    jobject image,
                                                                                    jfloat left,
                                                                                    jfloat top,
                                                                                    jfloat width,
                                                                                    jfloat height) {
    if (context == 0 || image == nullptr) {
        return nullptr;
    }
    try {
        auto *detector = reinterpret_cast<LandmarkDetector *>(context);
        std::vector<float> landmarks = detector->Detect(env, image, left, top, width, height);
        if (landmarks.empty()) {
            return nullptr;
        }
        jfloatArray result = env->NewFloatArray(static_cast<jsize>(landmarks.size()));
        if (result == nullptr) {
            return nullptr;
        }
        env->SetFloatArrayRegion(result, 0, static_cast<jsize>(landmarks.size()), landmarks.data());
        return result;
    } catch (const std::exception &e) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "detectFacialLandmarks failed: %s", e.what());
    } catch (...) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "detectFacialLandmarks failed: unknown error");
    }
    return nullptr;
}
extern "C"
JNIEXPORT jlong JNICALL
Java_com_appliedrec_videorecordingplugin_VideoRecordingPlugin_createNativeContext(JNIEnv *env,
                                                                                  jobject thiz,
                                                                                  jobject assetManager) {
    if (assetManager == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "createNativeContext failed: assetManager is null");
        return 0;
    }
    try {
        auto *detector = new LandmarkDetector(env, assetManager);
        return reinterpret_cast<jlong>(detector);
    } catch (const std::exception &e) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "createNativeContext failed: %s", e.what());
    } catch (...) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "createNativeContext failed: unknown error");
    }
    return 0;
}
extern "C"
JNIEXPORT void JNICALL
Java_com_appliedrec_videorecordingplugin_VideoRecordingPlugin_destroyNativeContext(JNIEnv *env,
                                                                                   jobject thiz,
                                                                                   jlong context) {
    if (context == 0) {
        return;
    }
    delete reinterpret_cast<LandmarkDetector *>(context);
}
