/** JSON-compatible home contributions shared by local manifests and future API responses. */
export interface HomeCategory {
    id: string;
    label: string;
    order?: number;
    filter?: 'category' | 'recommended';
}
export interface HomeTarget {
    pageId: string;
    search?: Record<string, string>;
}
export interface HomeBanner extends HomeTarget {
    id: string;
    title: string;
    description: string;
    image: string;
    order?: number;
    label?: string;
    position?: string;
}
export interface HomeRecommendation extends HomeTarget {
    taskOrder?: number;
    id: string;
    order?: number;
    badge?: string;
}
export interface HomeShowcase extends HomeBanner {
    category: string;
    recommended?: boolean;
}
export interface HomeTaskStarter extends HomeTarget {
    id: string;
    title: string;
    description: string;
    prompt: string;
    order?: number;
}
export interface HomeContent {
    starters: HomeTaskStarter[];
    categories: HomeCategory[];
    banners: HomeBanner[];
    recommendations: HomeRecommendation[];
    items: HomeShowcase[];
}
export interface HomeContentSource {
    moduleId: string;
    content: HomeContent;
}
export type HomeContentLoader = (signal: AbortSignal) => Promise<HomeContentSource[]>;

function record(value: unknown): Record<string, unknown> {
    if (!value || typeof value !== 'object' || Array.isArray(value)) throw new Error('Home content must be an object');
    return value as Record<string, unknown>;
}
function required(value: unknown, key: string): string {
    if (typeof value !== 'string' || !value.trim()) throw new Error(`Invalid home content ${key}`);
    return value;
}
function optional(value: unknown, key: string): string | undefined {
    return value === undefined ? undefined : required(value, key);
}

/** Resolve module-owned image imports when reading JSON; API payloads may use HTTPS URLs. */
export function defineHomeContent(raw: unknown, assets: Record<string, string> = {}): HomeContent {
    const source = record(raw);
    const read = <T>(key: string, parse: (item: Record<string, unknown>) => T): T[] => {
        const values = source[key] ?? [];
        if (!Array.isArray(values)) throw new Error(`Invalid home content ${key}`);
        const ids = new Set<string>();
        return values.map(value => {
            const item = record(value);
            const id = required(item.id, 'id');
            if (ids.has(id)) throw new Error(`Duplicate home content ${key} id: ${id}`);
            ids.add(id);
            return parse(item);
        });
    };
    const target = (item: Record<string, unknown>): HomeRecommendation => {
        if (item.order !== undefined && (typeof item.order !== 'number' || !Number.isFinite(item.order))) throw new Error('Invalid home content order');
        if (item.taskOrder !== undefined && (typeof item.taskOrder !== 'number' || !Number.isFinite(item.taskOrder))) throw new Error('Invalid task recommendation order');
        const search = item.search === undefined ? undefined : Object.fromEntries(
            Object.entries(record(item.search)).map(([key, value]) => [key, required(value, `search.${key}`)]),
        );
        return { taskOrder: item.taskOrder as number | undefined, id: required(item.id, 'id'), pageId: required(item.pageId, 'pageId'), search, order: item.order as number | undefined, badge: optional(item.badge, 'badge') };
    };
    const banner = (item: Record<string, unknown>): HomeBanner => {
        const key = required(item.image, 'image');
        const bundled = Object.hasOwn(assets, key);
        const image = bundled ? assets[key] : key;
        // Vite library builds inline imported covers. Only allow these through the module's asset map.
        const inlineCover = bundled && /^data:image\/(?:(?:webp|png|jpeg|avif|gif);base64|svg\+xml(?:;base64)?),/i.test(image);
        if (!inlineCover && !/^(https?:\/\/|\/|\.\/)/.test(image)) throw new Error(`Unknown home image asset: ${key}`);
        return { ...target(item), title: required(item.title, 'title'), description: required(item.description, 'description'), image,
            label: optional(item.label, 'label'), position: optional(item.position, 'position') };
    };
    const categories = read('categories', item => {
        const id = required(item.id, 'category.id');
        if (!/^[a-zA-Z0-9_-]+$/.test(id)) throw new Error('Invalid home category id');
        if (item.order !== undefined && (typeof item.order !== 'number' || !Number.isFinite(item.order))) throw new Error('Invalid home category order');
        if (item.filter !== undefined && item.filter !== 'category' && item.filter !== 'recommended') throw new Error('Invalid home category filter');
        return { id, label: required(item.label, 'category.label'), order: item.order as number | undefined, filter: (item.filter ?? 'category') as HomeCategory['filter'] };
    });
    return {
        categories,
        starters: read('starters', item => ({ ...target(item), title: required(item.title, 'title'), description: required(item.description, 'description'), prompt: required(item.prompt, 'prompt') })),
        banners: read('banners', banner),
        recommendations: read('recommendations', target),
        items: read('items', item => {
            if (typeof item.category !== 'string' || !categories.some(category => category.id === item.category && category.filter === 'category')) throw new Error('Invalid home content category');
            if (item.recommended !== undefined && typeof item.recommended !== 'boolean') throw new Error('Invalid home content recommended');
            return { ...banner(item), category: item.category as string, recommended: item.recommended as boolean | undefined };
        }),
    };
}

interface HomePageMetadata { id: string; moduleId: string; label: string; description: string }
/** Drop stale API entries and contributions from omitted modules before rendering or navigation. */
export function createHomeCatalog<P extends HomePageMetadata>(pages: readonly P[], sources: readonly HomeContentSource[]) {
    const collect = <T extends HomeTarget & { id: string; order?: number }>(key: 'banners' | 'recommendations' | 'items' | 'starters') => {
        const ids = new Set<string>();
        return sources.flatMap(source => {
            if (!pages.some(page => page.moduleId === source.moduleId)) return [];
            return (source.content[key] as T[]).flatMap(item => {
                const page = pages.find(page => page.id === item.pageId && page.moduleId === source.moduleId);
                const id = `${source.moduleId}:${item.id}`;
                if (!page || ids.has(id)) return [];
                ids.add(id);
                return [{ ...item, id, page, moduleId: source.moduleId }];
            });
        }).sort((a, b) => (a.order ?? 100) - (b.order ?? 100));
    };
    const items = collect<HomeShowcase>('items');
    const seenCategories = new Set<string>();
    const categories = sources.filter(source => pages.some(page => page.moduleId === source.moduleId))
        .flatMap(source => source.content.categories)
        .sort((a, b) => (a.order ?? 100) - (b.order ?? 100))
        .filter(category => {
            if (seenCategories.has(category.id)) return false;
            if (!items.some(item => category.filter === 'recommended' ? item.recommended : item.category === category.id)) return false;
            seenCategories.add(category.id);
            return true;
        });
    return {
        categories,
        starters: collect<HomeTaskStarter>('starters'),
        banners: collect<HomeBanner>('banners'),
        recommendations: collect<HomeRecommendation>('recommendations'),
        items,
    };
}
