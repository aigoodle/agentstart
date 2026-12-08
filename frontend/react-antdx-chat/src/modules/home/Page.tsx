import { useState } from 'react';
import InspirationGallery from '../../platform/ui/InspirationGallery';
import { ArrowRightOutlined, AppstoreOutlined } from '@ant-design/icons';
import { useHomeCatalog } from '../../platform/home';
import { useWorkspaceNavigation } from '../../platform/navigation';
import './home.css';


function Cover({ src, position, eager = false }: { src: string; position?: string; eager?: boolean }) {
    const [failed, setFailed] = useState(false);
    return failed ? <span className="home-cover-fallback"><AppstoreOutlined /><span>封面暂不可用</span></span> : (
        <img src={src} alt="" loading={eager ? 'eager' : 'lazy'} style={{ objectPosition: position }} onError={() => setFailed(true)} />
    );
}

export default function HomePage() {
    const catalog = useHomeCatalog();
    const { navigate } = useWorkspaceNavigation();
    return (
        <div className="home-discover">
            <h1 className="sr-only">工作台：发现应用与创作灵感</h1>
            {catalog.banners.length > 0 && <section className="home-promotions" data-count={catalog.banners.length} aria-label="精选应用">
                {catalog.banners.map((banner, index) => (
                    <button key={banner.id} className={`home-promotion ${index === 0 ? 'is-featured' : ''}`} onClick={() => navigate(banner.pageId, banner.search)}>
                        <Cover key={banner.image} src={banner.image} position={banner.position} eager />
                        <span className="home-promotion-shade" />
                        <span className="home-promotion-copy">
                            {banner.label && <span className="home-promotion-label">{banner.label}</span>}
                            <strong>{banner.title}</strong>
                            <span className="home-promotion-description">{banner.description}</span>
                            <span className="home-promotion-action">立即探索 <ArrowRightOutlined /></span>
                        </span>
                    </button>
                ))}
            </section>}

            <section className="home-applications" aria-labelledby="home-applications-title">
                <div className="home-section-heading">
                    <h2 id="home-applications-title">推荐应用</h2>
                    <span>让每一个想法，都有趁手的工具</span>
                </div>
                {catalog.recommendations.length ? <div className="home-app-grid">
                    {catalog.recommendations.map((item, index) => (
                        <button key={item.id} className={`home-app home-app-tone-${index % 4}`} onClick={() => navigate(item.pageId, item.search)} title={item.page.description}>
                            <span className="home-app-icon">{item.page.icon}</span>
                            <span className="home-app-copy">
                                <span className="home-app-title"><span className="home-app-name">{item.page.label}</span>
                                    {item.badge && <span className="home-app-badge">{item.badge}</span>}
                                </span>
                                <span className="home-app-description">{item.page.description}</span>
                            </span>
                        </button>
                    ))}
                </div> : <div className="home-empty">暂无推荐应用，请从侧栏选择工作内容。</div>}
            </section>

            <InspirationGallery />
        </div>
    );
}
