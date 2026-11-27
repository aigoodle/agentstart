import { useEffect, useReducer } from "react";
import { defaultQuote } from "./model";
import { initialWorkflow, workflowReducer } from "./workflow";

export default function useEngineeringAgent() {
    const [state, dispatch] = useReducer(
        workflowReducer,
        defaultQuote,
        initialWorkflow,
    );
    const runId = state.run?.id;
    useEffect(() => {
        if (runId === undefined) return;
        const timers = [
            window.setTimeout(
                () => dispatch({ type: "tick", id: runId, progress: 1 }),
                650,
            ),
            window.setTimeout(
                () => dispatch({ type: "tick", id: runId, progress: 2 }),
                1400,
            ),
            window.setTimeout(
                () => dispatch({ type: "done", id: runId }),
                2300,
            ),
        ];
        return () => timers.forEach(window.clearTimeout);
    }, [runId]);
    return { state, dispatch };
}
