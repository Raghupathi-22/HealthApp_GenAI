// KPI card used on the dashboard/analytics: icon, title, value, optional subtitle and status color.
import { Avatar, Box, Card, CardContent, Skeleton, Typography } from '@mui/material';
import { alpha } from '@mui/material/styles';

export default function StatCard({ title, value, subtitle, icon, color = 'primary', loading = false, onClick }) {
  return (
    <Card
      sx={{ height: '100%', cursor: onClick ? 'pointer' : 'default' }}
      onClick={onClick}
      role={onClick ? 'button' : undefined}
      aria-label={onClick ? `${title}: ${value}` : undefined}
      tabIndex={onClick ? 0 : undefined}
    >
      <CardContent sx={{ display: 'flex', alignItems: 'center', gap: 2 }}>
        {icon && (
          <Avatar
            variant="rounded"
            sx={(t) => ({
              bgcolor: alpha(t.palette[color]?.main || t.palette.primary.main, 0.12),
              color: t.palette[color]?.main || t.palette.primary.main,
              width: 52,
              height: 52,
            })}
            aria-hidden="true"
          >
            {icon}
          </Avatar>
        )}
        <Box sx={{ minWidth: 0 }}>
          <Typography variant="body2" color="text.secondary" noWrap>
            {title}
          </Typography>
          {loading ? (
            <Skeleton width={80} height={36} />
          ) : (
            <Typography variant="h5" component="p" data-testid="stat-value">
              {value}
            </Typography>
          )}
          {subtitle && (
            <Typography variant="caption" color="text.secondary">
              {subtitle}
            </Typography>
          )}
        </Box>
      </CardContent>
    </Card>
  );
}
