// Centered card layout used by the public Login/Register pages.
import { Avatar, Box, Card, CardContent, Stack, Typography } from '@mui/material';
import LocalHospitalIcon from '@mui/icons-material/LocalHospital';

export default function AuthLayout({ title, subtitle, children }) {
  return (
    <Box
      component="main"
      sx={(t) => ({
        minHeight: '100vh',
        display: 'flex',
        alignItems: 'center',
        justifyContent: 'center',
        p: 2,
        background:
          t.palette.mode === 'dark'
            ? 'linear-gradient(135deg, #0f1720 0%, #12303f 100%)'
            : 'linear-gradient(135deg, #e6f4f9 0%, #e9f7f3 100%)',
      })}
    >
      <Card sx={{ width: '100%', maxWidth: 440 }}>
        <CardContent sx={{ p: { xs: 3, sm: 4 } }}>
          <Stack spacing={1} sx={{ alignItems: 'center', mb: 3 }}>
            <Avatar variant="rounded" sx={{ bgcolor: 'primary.main', width: 48, height: 48 }} aria-hidden="true">
              <LocalHospitalIcon />
            </Avatar>
            <Typography variant="h5" component="h1">
              {title}
            </Typography>
            {subtitle && (
              <Typography variant="body2" color="text.secondary" align="center">
                {subtitle}
              </Typography>
            )}
          </Stack>
          {children}
        </CardContent>
      </Card>
    </Box>
  );
}
