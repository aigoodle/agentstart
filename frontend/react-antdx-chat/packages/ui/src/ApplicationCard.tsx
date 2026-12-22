import { useState } from 'react';
import { StarFilled, StarOutlined } from '@ant-design/icons';
import { useApplications, type WorkspaceApplication } from '@agentstart/sdk/applications';
import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';
import { toggleFavoriteApplication, useApplicationState } from '@agentstart/sdk/application-state';
import './application-card.css';

export default function ApplicationCard({ item, showCover = true }: { item: WorkspaceApplication; showCover?: boolean }) {
    const { navigate } = useWorkspaceNavigation();
    const { favorites } = useApplicationState();
    const favorite = favorites.includes(item.id);
    const [failedCover, setFailedCover] = useState<string | undefined>();
    const cover = item.application.cover;
    const applications = useApplications();
    // When a module supplies one shared screenshot, distinguish the other tools by their own icons.
    const coverOwner = showCover && cover ? applications.find(app => app.application.cover === cover) : undefined;
    return <article className="catalog-card" data-category={item.application.category} data-view={showCover ? "cover" : "icon"}>
        <button className="catalog-card-open" onClick={() => navigate(item.id)} aria-label={`打开应用：${item.label}`}>
            {showCover ? <span className="catalog-card-cover">
                {cover && failedCover !== cover && (!coverOwner || coverOwner.id === item.id)
                    ? <img src={cover} alt="" loading="lazy" style={{ objectPosition: item.application.coverPosition }} onError={() => setFailedCover(cover)} />
                    : <span className="catalog-card-placeholder" aria-hidden>{item.icon}</span>}
            </span> : <span className="catalog-card-icon">{item.icon}</span>}
            <span className="catalog-card-copy">
                <span className="catalog-card-category">{item.application.category}</span>
                <h2 title={item.label}>{item.label}</h2>
            </span>
            <span className="catalog-card-summary" title={item.application.summary}>{item.application.summary}</span>
        </button>
        <button className={`catalog-card-favorite ${favorite ? 'is-favorite' : ''}`} aria-label={`${favorite ? '取消收藏' : '收藏'} ${item.label}`}
            aria-pressed={favorite} onClick={() => toggleFavoriteApplication(item.id)}>
            {favorite ? <StarFilled /> : <StarOutlined />}
        </button>
    </article>;
}
