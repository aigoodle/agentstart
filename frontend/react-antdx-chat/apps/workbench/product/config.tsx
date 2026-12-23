import type { WorkbenchCustomization } from '@agentstart/runtime'

// Customer-owned. Register modules in ../modules.json. Keep overrides small.
const product: WorkbenchCustomization & { title: string } = {
    title: 'AgentStart 智能体工作空间',
    brand: 'AgentStart',
    // logo: <img src="/chat/company.svg" alt="" width={30} />,
    // sidebarFooter: <a href="/help">帮助中心</a>,
    // pages: { home: () => import('./HomePage') },
}
export default product
