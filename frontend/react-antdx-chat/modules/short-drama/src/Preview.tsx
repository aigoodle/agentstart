import { useState } from 'react';
import type { DramaProject, Episode } from './model';
import Monitor from './Monitor';

export default function Preview({ episode, project }: { episode: Episode; project: DramaProject }) {
    const [id, select] = useState('');
    const [muted, setMuted] = useState(episode.muted ?? false);
    const selected = episode.shots.find((s) => s.id === id) ?? episode.shots[0];
    if (!selected) return null;
    return (
        <Monitor
            episode={episode}
            ratio={project.ratio}
            selected={selected}
            select={select}
            subtitles={episode.subtitles ?? true}
            muted={muted}
            toggleMute={() => setMuted(!muted)}
        />
    );
}
