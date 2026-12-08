declare module "virtual:workspace-modules" {
    const modules: readonly import("@agentstart/sdk/modules").WorkspaceModule[];
    export default modules;
}
