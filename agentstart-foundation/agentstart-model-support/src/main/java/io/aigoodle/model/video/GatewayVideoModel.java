package io.aigoodle.model.video;

import java.io.IOException;
import java.nio.file.Path;

/** Private gateway. First frames travel inline and finished files are read from its authenticated content API. */
public interface GatewayVideoModel extends VideoModel {
    void download(String taskId, Path target) throws IOException;

    /** Correlate the gateway job even if its submission response is lost. */
    default String submit(VideoRequest request, String taskId) {
        return submit(request);
    }

    /** Closed set of safe errors. Gateway response text can contain prompts or signed URLs. */
    static String failureMessage(String code) {
        return switch (code) {
            case "video_gpu_out_of_memory" -> "本地视频模型显存不足，请释放显存后重试";
            case "video_model_start_failed" -> "本地视频模型启动失败，请检查模型日志与权重";
            case "video_model_start_timeout" -> "本地视频模型启动超时";
            case "video_inference_timeout" -> "本地视频模型推理超时";
            case "video_inference_http" -> "本地推理接口返回错误";
            case "video_inference_failed" -> "本地视频推理失败，请检查模型日志";
            case "video_invalid_mp4" -> "本地模型未返回有效的 MP4 文件";
            case "video_encode_failed" -> "视频转码失败，请检查 FFmpeg 日志";
            case "video_incomplete" -> "生成的视频帧数不足或文件不完整";
            case "video_write_failed" -> "本地成片写入失败";
            case "video_disk_full" -> "本地视频存储空间不足";
            case "service_restarted" -> "本地模型服务重启，视频任务已中断";
            case "video_generation_failed" -> "本地视频生成失败，请按任务编号检查网关日志";
            default -> null;
        };
    }
}
