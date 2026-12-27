import '@agentstart/runtime/style.css';
import { Workbench } from '@agentstart/runtime';
import modules from 'virtual:workspace-modules';
import product from '../product/config';

export default function WorkspaceApp() {
    return <Workbench modules={modules} customization={product} />;
}
