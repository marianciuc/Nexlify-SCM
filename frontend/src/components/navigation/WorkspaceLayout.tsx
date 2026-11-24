import type { WorkspaceId } from '@/lib/access';
import { AppShell } from '@/patterns/AppShell';

interface WorkspaceLayoutProps {
  /** Workspace whose sidebar (menu, switcher, marker) is shown. */
  workspace: WorkspaceId;
  bannerAriaLabel: string;
}

/**
 * Layout of the desktop workspace routes (`/buyer`, `/supplier`, `/logistics`, `/admin`, `/company`).
 * Kept for the existing route files; the shell itself is the PAT-01 pattern {@link AppShell}.
 */
export function WorkspaceLayout({ workspace, bannerAriaLabel }: WorkspaceLayoutProps) {
  return <AppShell workspace={workspace} bannerAriaLabel={bannerAriaLabel} />;
}

export default WorkspaceLayout;
