import type { CSSProperties } from 'react';
import { theme } from 'antd';
export function useOfficeTheme():CSSProperties {
 const {token}=theme.useToken();
 return {'--office-dialog-surface':token.colorBgElevated,'--office-dialog-ink':token.colorText,'--office-dialog-muted':token.colorTextSecondary,'--office-dialog-border':token.colorBorderSecondary,'--office-dialog-fill':token.colorFillAlter} as CSSProperties;
}
