import { useCallback } from 'react';

// Each visible thumbnail or preview owns its URL, including the enlarged view.
export function useLocalMedia(file?: File) {
    return useCallback((node: HTMLImageElement | HTMLVideoElement | null) => {
        if (!node || !file) return;
        const src = URL.createObjectURL(file);
        node.src = src;
        return () => URL.revokeObjectURL(src);
    }, [file]);
}
