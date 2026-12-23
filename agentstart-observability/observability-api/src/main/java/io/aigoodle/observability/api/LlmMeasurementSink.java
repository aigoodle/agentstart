package io.aigoodle.observability.api;

/**
 * 模型调用计量出口。接收一次已完成的供应商尝试，计价和存储由宿主决定。
 * 运行时只负责生成计量事件，未装配此接口时仍会执行预算限制和链路追踪。
 */
@FunctionalInterface
public interface LlmMeasurementSink {
    void record(LlmCallMeasurement measurement);
}
