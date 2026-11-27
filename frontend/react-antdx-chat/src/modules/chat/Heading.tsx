import { useWorkspaceServices } from '../../platform/services';

export default function ChatHeading() {
  const { tasks, activeTask } = useWorkspaceServices();
  return <strong>{tasks.find(task => task.key === activeTask)?.label || '新建任务'}</strong>;
}
