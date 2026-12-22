export type Vote = 'like' | 'dislike';
const storageKey = 'agentstart.chat.message-votes.v1';

// History uses the conversation and turn index. Distinguish regenerated answers without storing their text.
export function answerKey(turn: string, content: string) {
    let hash = 2166136261;
    for (let i = 0; i < content.length; i++) hash = Math.imul(hash ^ content.charCodeAt(i), 16777619);
    return turn + ':' + (hash >>> 0).toString(36);
}

function readVotes() {
    const votes = new Map<string, Vote>();
    try {
        const entries: unknown = JSON.parse(localStorage.getItem(storageKey) ?? '[]');
        if (Array.isArray(entries)) {
            for (const entry of entries) {
                if (Array.isArray(entry) && typeof entry[0] === 'string' && (entry[1] === 'like' || entry[1] === 'dislike')) {
                    votes.set(entry[0], entry[1]);
                }
            }
        }
    } catch { /* Storage may be unavailable in an embedded window. */ }
    return votes;
}

export function getVote(key: string) {
    return readVotes().get(key);
}

export function saveVote(key: string, vote?: Vote) {
    const votes = readVotes();
    votes.delete(key);
    if (vote) votes.set(key, vote);
    try {
        localStorage.setItem(storageKey, JSON.stringify([...votes].slice(-500)));
    } catch { /* The button still reflects the vote for the current view. */ }
}
