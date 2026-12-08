import { createContext, useContext } from "react";
import type { ModuleRegistry } from "./modules";
import type { createHomeCatalog } from "./home-content";

export type HomeCatalog = ReturnType<typeof createHomeCatalog<ModuleRegistry['pages'][number]>>;
export const HomeCatalogContext = createContext<HomeCatalog>({ starters: [], categories: [], banners: [], recommendations: [], items: [] });
export function useHomeCatalog() {
    return useContext(HomeCatalogContext);
}
