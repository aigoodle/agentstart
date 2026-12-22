import type { SubmissionTag } from '@agentstart/sdk/submission';
/** Same labels for initial string controls and persisted numeric snapshots. */
export function describeStudio(values: Record<string, unknown>): SubmissionTag[] {
    if (values.mode === 'image' || values.duration === undefined) return [];
    return [
        { label: '画幅', value: values.mode === 'image-video' ? '跟随首帧' : String(values.ratio ?? '9:16'), kind: 'parameter' },
        { label: '风格', value: String(values.style ?? '商业摄影'), kind: 'parameter' },
        ...(values.mode !== 'image' && values.duration !== undefined ? [{ label: '时长', value: `${values.duration} 秒`, kind: 'parameter' as const }] : []),
    ];
}
