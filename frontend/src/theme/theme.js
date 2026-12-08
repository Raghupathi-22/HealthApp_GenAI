// MUI theme factory: healthcare palette (calm teal/blue), typography and component overrides.
// `createAppTheme(mode)` returns a light or dark theme; ColorModeContext toggles between them.
import { alpha, createTheme, responsiveFontSizes } from '@mui/material/styles';

const brand = {
  primary: '#0b6e99',
  secondary: '#14a38b',
  success: '#2e9e5b',
  warning: '#f2a516',
  error: '#d64545',
  info: '#3a86ff',
};

export function createAppTheme(mode = 'light') {
  const isDark = mode === 'dark';
  let theme = createTheme({
    palette: {
      mode,
      primary: { main: isDark ? '#4fb3d9' : brand.primary, contrastText: '#ffffff' },
      secondary: { main: brand.secondary, contrastText: '#ffffff' },
      success: { main: brand.success },
      warning: { main: brand.warning },
      error: { main: brand.error },
      info: { main: brand.info },
      background: isDark
        ? { default: '#0f1720', paper: '#16212c' }
        : { default: '#f4f7fa', paper: '#ffffff' },
      ...(isDark ? {} : { text: { primary: '#1c2b36', secondary: '#5b6b78' } }),
      divider: isDark ? 'rgba(255,255,255,0.08)' : 'rgba(16,42,67,0.08)',
    },
    shape: { borderRadius: 12 },
    typography: {
      fontFamily: '"Inter", "Roboto", "Segoe UI", "Helvetica Neue", Arial, sans-serif',
      h1: { fontWeight: 700 },
      h2: { fontWeight: 700 },
      h3: { fontWeight: 700 },
      h4: { fontWeight: 700, letterSpacing: '-0.01em' },
      h5: { fontWeight: 600 },
      h6: { fontWeight: 600 },
      subtitle1: { fontWeight: 500 },
      button: { textTransform: 'none', fontWeight: 600 },
    },
    components: {
      MuiCssBaseline: {
        styleOverrides: {
          body: { scrollbarWidth: 'thin' },
        },
      },
      MuiButton: {
        defaultProps: { disableElevation: true },
        styleOverrides: { root: { borderRadius: 10, paddingInline: 16 } },
      },
      MuiCard: {
        defaultProps: { elevation: 0 },
        styleOverrides: {
          root: ({ theme: t }) => ({
            border: `1px solid ${t.palette.divider}`,
            borderRadius: 16,
          }),
        },
      },
      MuiPaper: {
        styleOverrides: { rounded: { borderRadius: 16 } },
      },
      MuiAppBar: {
        defaultProps: { elevation: 0, color: 'inherit' },
        styleOverrides: {
          root: ({ theme: t }) => ({
            borderBottom: `1px solid ${t.palette.divider}`,
            backgroundColor: alpha(t.palette.background.paper, 0.9),
            backdropFilter: 'blur(8px)',
          }),
        },
      },
      MuiChip: { styleOverrides: { root: { fontWeight: 600 } } },
      MuiTextField: { defaultProps: { fullWidth: true, size: 'medium' } },
      MuiDialog: { styleOverrides: { paper: { borderRadius: 16 } } },
      MuiListItemButton: {
        styleOverrides: {
          root: ({ theme: t }) => ({
            borderRadius: 10,
            marginInline: 8,
            '&.Mui-selected': {
              backgroundColor: alpha(t.palette.primary.main, 0.12),
              color: t.palette.primary.main,
              '& .MuiListItemIcon-root': { color: t.palette.primary.main },
            },
          }),
        },
      },
      MuiTableCell: { styleOverrides: { head: { fontWeight: 600 } } },
      MuiLinearProgress: { styleOverrides: { root: { borderRadius: 6, height: 8 } } },
    },
  });
  theme = responsiveFontSizes(theme);
  return theme;
}

export default createAppTheme;
