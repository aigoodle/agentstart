declare module "virtual:workspace-modules" {
    const modules: readonly import("./platform/modules").WorkspaceModule[];
    export default modules;
}
