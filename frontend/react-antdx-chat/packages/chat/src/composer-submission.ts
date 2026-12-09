/** One gate per mounted composer. Business transports retain execution/cancellation ownership. */
export function createComposerSubmitter() {
    let submitting = false;
    return async (request: {
        text: string;
        blocked: boolean;
        readDraft: () => string;
        validate: () => string | undefined;
        submit: () => boolean | void | Promise<boolean | void>;
        clear: () => void;
        clearOnSubmit: boolean;
        onPending: (pending: boolean) => void;
        onError: (error: string) => void;
    }) => {
        if (request.blocked || submitting) return;
        submitting = true;
        const draft = request.readDraft();
        try {
            const validation = !request.text.trim() ? '请先输入内容' : request.validate();
            if (validation) { request.onError(validation); return; }
            request.onError('');
            request.onPending(true);
            const accepted = await request.submit();
            if (accepted !== false && request.clearOnSubmit && request.readDraft() === draft) request.clear();
        } catch (failure) {
            request.onError(failure instanceof Error ? failure.message : '提交失败，请重试');
        } finally {
            submitting = false;
            request.onPending(false);
        }
    };
}
