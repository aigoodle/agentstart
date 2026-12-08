import { useState } from 'react';
import { StarFilled, StarOutlined } from '@ant-design/icons';
import type { WorkspaceApplication } from '@agentstart/sdk/applications';
import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';
import { toggleFavoriteApplication, useApplicationState } from '@agentstart/sdk/application-state';
import './application-card.css';

export default function ApplicationCard({ item }: { item: WorkspaceApplication }) {
    const { navigate } = useWorkspaceNavigation();
    const { favorites } = useApplicationState();
    const favorite = favorites.includes(item.id);
    const [failedCover, setFailedCover] = useState<string | undefined>();
    const cover = item.application.cover;
    return <article className="catalog-card">
        <button className="catalog-card-open" onClick={() => navigate(item.id)} aria-label={`打开应用：${item.label}`}>
            <span className="catalog-card-cover">
                {cover && failedCover !== cover
                    ? <img src={cover} alt="" loading="lazy" style={{ objectPosition: item.application.coverPosition }} onError={() => setFailedCover(cover)} />
                    : <span className="catalog-card-placeholder">{item.icon}<span>{item.application.category}</span></span>}
            </span>
            <span className="catalog-card-copy">
                <span className="catalog-card-category">{item.application.category}</span>
                <h2 title={item.label}>{item.label}</h2>
                <span className="catalog-card-summary" title={item.application.summary}>{item.application.summary}</span>
            </span>
        </button>
        <button className={`catalog-card-favorite ${favorite ? 'is-favorite' : ''}`} aria-label={`${favorite ? '取消收藏' : '收藏'} ${item.label}`}
            aria-pressed={favorite} onClick={() => toggleFavoriteApplication(item.id)}>
            {favorite ? <StarFilled /> : <StarOutlined />}
        </button>
    </article>;
}
