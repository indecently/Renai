package com.google.mediapipe.tasks.vision.imagegenerator;

import com.google.mediapipe.calculator.proto.StableDiffusionIterateCalculatorOptionsProto.StableDiffusionIterateCalculatorOptions;
import com.google.mediapipe.tasks.core.ErrorListener;
import com.google.mediapipe.tasks.vision.imagegenerator.proto.ImageGeneratorGraphOptionsProto.ImageGeneratorGraphOptions;
import com.google.protobuf.Any;
import java.util.Optional;

/**
 * Package-private compatibility subclass of {@link ImageGenerator.ImageGeneratorOptions} compiled
 * against {@code protobuf-javalite 4.26.1} so {@code Any.Builder.build()} resolves to the
 * {@code GeneratedMessageLite} return descriptor instead of the older covariantly overridden
 * {@code com.google.protobuf.Any} descriptor compiled into {@code tasks-vision-image-generator}.
 *
 * <p>Configures a 256x256 output resolution by default so the ML Drift OpenCL VAE decoder graph
 * initializes within mobile memory limits on 8 GB Android devices (~3.7 GB peak RSS instead of
 * ~5.0+ GB at 512x512).
 */
public final class CompatibleImageGeneratorOptions extends ImageGenerator.ImageGeneratorOptions {
    public static final int DEFAULT_OUTPUT_WIDTH = 256;
    public static final int DEFAULT_OUTPUT_HEIGHT = 256;

    private final String modelDirectoryPath;
    private final int outputImageWidth;
    private final int outputImageHeight;

    public CompatibleImageGeneratorOptions(String modelDirectoryPath) {
        this(modelDirectoryPath, DEFAULT_OUTPUT_WIDTH, DEFAULT_OUTPUT_HEIGHT);
    }

    public CompatibleImageGeneratorOptions(
            String modelDirectoryPath, int outputImageWidth, int outputImageHeight) {
        this.modelDirectoryPath = modelDirectoryPath;
        this.outputImageWidth = outputImageWidth;
        this.outputImageHeight = outputImageHeight;
    }

    @Override
    String imageGeneratorModelDirectory() {
        return modelDirectoryPath;
    }

    @Override
    Optional<String> loraWeightsFilePath() {
        return Optional.empty();
    }

    @Override
    ModelType modelType() {
        return ModelType.SD_1;
    }

    @Override
    Optional<ErrorListener> errorListener() {
        return Optional.empty();
    }

    @Override
    public Any convertToAnyProto() {
        StableDiffusionIterateCalculatorOptions iterateOptions =
                StableDiffusionIterateCalculatorOptions.newBuilder()
                        .setBaseSeed(0)
                        .setFileFolder(modelDirectoryPath)
                        .setModelType(StableDiffusionIterateCalculatorOptions.ModelType.SD_1)
                        .setOutputImageWidth(outputImageWidth)
                        .setOutputImageHeight(outputImageHeight)
                        .setEmitEmptyPacket(true)
                        .setShowEveryNIteration(100)
                        .build();
        ImageGeneratorGraphOptions graphOptions =
                ImageGeneratorGraphOptions.newBuilder()
                        .setText2ImageModelDirectory(modelDirectoryPath)
                        .setStableDiffusionIterateOptions(iterateOptions)
                        .build();
        return Any.newBuilder()
                .setTypeUrl("type.googleapis.com/mediapipe.tasks.vision.image_generator.proto.ImageGeneratorGraphOptions")
                .setValue(graphOptions.toByteString())
                .build();
    }
}
