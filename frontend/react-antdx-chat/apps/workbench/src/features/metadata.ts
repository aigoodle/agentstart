import features from '../../features.json';
/** Workbench-owned features share the registration contract, without becoming installable packages. */
export function featureMetadata(id: string) {
    const feature = features.find(item => item.id === id);
    if (!feature) throw new Error(`Unknown workbench feature: ${id}`);
    return feature;
}
