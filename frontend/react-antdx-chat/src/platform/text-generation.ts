import { createContext, useContext } from 'react';
export interface TextGenerationRequest {
    prompt: string;
    signal: AbortSignal;
}
export type TextGenerator = (request: TextGenerationRequest) => Promise<string>;
export const TextGenerationContext = createContext<TextGenerator | null>(null);
export function useTextGenerator(): TextGenerator {
    const generate = useContext(TextGenerationContext);
    if (!generate) throw new Error('文本生成服务未装配');
    return generate;
}
