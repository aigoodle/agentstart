import { useState } from 'react';
import type { DigitalHumanProject } from './model';
import './project-frame.css';

type Layer = 'headline' | 'subtitle';

interface FrameProps {
    project: DigitalHumanProject;
    photo?: string;
    actorName: string;
    error?: string;
    caption?: string;
    width?: number;
    selected?: string;
    onSelect?: (layer: Layer) => void;
}

/** Keep the same crop and text layers in the editor and in read-only message previews. */
export default function ProjectFrame({ project, photo, actorName, error, caption, width, selected, onSelect }: FrameProps) {
    const [broken, setBroken] = useState<string>();
    const { background, actorScale, headline, subtitle, ratio } = project;
    const TextLayer = onSelect ? 'button' : 'span';
    const layer = (name: Layer) => ({
        className: 'dh-' + name + (selected === name ? ' is-selected' : ''),
        onClick: onSelect && (() => onSelect(name)),
    });
    return <span className="dh-canvas" aria-label="数字人画面预览" style={{
        width, aspectRatio: ratio.replace(':', '/'), background: background === 'original' ? '#edf0f5' : background,
    }}>
        {photo && broken !== photo
            ? <img className={background === 'original' ? 'dh-actor' : 'dh-actor is-inset'}
                src={photo} alt={actorName} onError={() => setBroken(photo)} style={{ transform: 'scale(' + actorScale / 100 + ')' }} />
            : <span className="dh-photo-state">{error || broken ? (onSelect ? '人物不可用，请重新选择素材' : '人物图不可用') : '正在读取人物…'}</span>}
        {headline && <TextLayer {...layer('headline')}>{headline}</TextLayer>}
        {subtitle.enabled && caption && <TextLayer {...layer('subtitle')} style={{
            color: subtitle.color, background: subtitle.background, fontSize: subtitle.fontSize / 7.2 + 'cqw',
            bottom: subtitle.bottom + '%', textShadow: subtitle.stroke ? '1px 1px 0 #111,-1px -1px 0 #111,1px -1px 0 #111,-1px 1px 0 #111' : 'none',
        }}>{caption}</TextLayer>}
    </span>;
}
