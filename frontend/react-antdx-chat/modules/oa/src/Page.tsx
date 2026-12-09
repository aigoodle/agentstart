import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';
import { OaWorkspace } from './OaWorkspace';
import { viewLabels } from './model';
import type { OaView } from './types';
export default function Page() {
  const { location, navigate } = useWorkspaceNavigation();
  const requested = location.search.get('view') || 'overview';
  const view = Object.hasOwn(viewLabels, requested) ? requested as OaView : 'overview';
  return <OaWorkspace view={view} onViewChange={next => navigate('oa', next === 'overview' ? {} : { view: next })} />;
}
