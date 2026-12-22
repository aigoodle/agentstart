import { useState } from 'react';
import { AppstoreOutlined, ArrowRightOutlined, DownOutlined, UpOutlined } from '@ant-design/icons';
import { useHomeCatalog } from '@agentstart/sdk/home';
import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';
import InspirationGallery from '@agentstart/ui/InspirationGallery';
import './home.css';

function FeaturedApps() {
    const { banners } = useHomeCatalog();
    const { navigate } = useWorkspaceNavigation();
    if (!banners.length) return null;

    return <section className="home-promotions" aria-label="精选应用">
        {banners.map((banner, index) => (
            <button key={banner.id} className="home-promotion" title={banner.description}
                aria-label={banner.title} onClick={() => navigate(banner.pageId, banner.search)}>
                <img key={banner.image} src={banner.image} alt="" fetchPriority={index === 0 ? 'high' : 'auto'}
                    style={{ objectPosition: banner.position }}
                    onLoad={({ currentTarget: image }) => image.toggleAttribute('data-portrait', image.naturalWidth < image.naturalHeight)}
                    onError={({ currentTarget: image }) => { image.hidden = true; }} />
                <span className="home-promotion-copy">
                    {banner.label && <span className="home-promotion-label">{banner.page.icon}{banner.label}</span>}
                    <strong>{banner.title}</strong>
                    <span className="home-promotion-description">{banner.description}</span>
                    <span className="home-promotion-action">
                        <span className="home-promotion-target">{banner.page.label}</span>
                        <span className="home-promotion-explore">立即探索</span>
                        <ArrowRightOutlined />
                    </span>
                </span>
            </button>
        ))}
    </section>;
}

export default function HomePage() {
    const { recommendations } = useHomeCatalog();
    const { navigate } = useWorkspaceNavigation();
    const [expanded, setExpanded] = useState(false);
    const canExpand = recommendations.length > 8;
    return (
        <div className="home-discover">
            <h1 className="sr-only">工作台：发现应用与创作灵感</h1>
            <FeaturedApps />
            <section className="home-applications" aria-labelledby="home-applications-title">
                <div className="home-section-heading">
                    <h2 id="home-applications-title">推荐应用</h2>
                    {canExpand && <button aria-controls="home-app-grid" aria-expanded={expanded} onClick={() => setExpanded(!expanded)}>
                        {expanded ? <>收起 <UpOutlined aria-hidden /></> : <>展开全部 {recommendations.length} <DownOutlined aria-hidden /></>}
                    </button>}
                </div>
                {recommendations.length ? <div className="home-app-grid" id="home-app-grid" data-compact={canExpand && !expanded}>
                    {recommendations.map((item, index) => (
                        <button key={item.id} className={`home-app home-app-tone-${index % 8}`}
                            onClick={() => navigate(item.pageId, item.search)} title={item.page.description}>
                            <span className="home-app-icon">{item.page.icon}</span>
                            <span className="home-app-copy">
                                <span className="home-app-title"><span className="home-app-name">{item.page.label}</span>
                                    {item.badge && <span className="home-app-badge">{item.badge}</span>}
                                </span>
                                <span className="home-app-description">{item.page.description}</span>
                            </span>
                        </button>
                    ))}
                </div> : <div className="home-empty"><AppstoreOutlined />暂无推荐应用，请从侧栏选择工作内容。</div>}
            </section>
            <InspirationGallery />
        </div>
    );
}
