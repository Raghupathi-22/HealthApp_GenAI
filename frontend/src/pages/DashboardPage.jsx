// Dashboard: KPI stat cards, next appointment, medication adherence, mini trend charts
// and recent reports — a one-glance overview of the patient's health.
import { useQuery } from '@tanstack/react-query';
import { useNavigate } from 'react-router-dom';
import {
  Box,
  Button,
  Card,
  CardContent,
  CardHeader,
  Chip,
  Grid,
  LinearProgress,
  List,
  ListItem,
  ListItemIcon,
  ListItemText,
  Stack,
  Typography,
} from '@mui/material';
import EventOutlinedIcon from '@mui/icons-material/EventOutlined';
import MedicationOutlinedIcon from '@mui/icons-material/MedicationOutlined';
import DescriptionOutlinedIcon from '@mui/icons-material/DescriptionOutlined';
import FavoriteBorderIcon from '@mui/icons-material/FavoriteBorder';
import VideocamOutlinedIcon from '@mui/icons-material/VideocamOutlined';
import PlaceOutlinedIcon from '@mui/icons-material/PlaceOutlined';
import { dashboardApi } from '../api/dashboardApi';
import { analyticsApi } from '../api/analyticsApi';
import { medicationsApi } from '../api/medicationsApi';
import StatCard from '../components/common/StatCard';
import PageHeader from '../components/common/PageHeader';
import EmptyState from '../components/common/EmptyState';
import ErrorState from '../components/common/ErrorState';
import MiniAreaChart from '../components/charts/MiniAreaChart';
import { useAuth } from '../context/AuthContext';
import { queryKeys } from '../hooks/queryKeys';
import { useDocumentTitle } from '../hooks/useDocumentTitle';
import { REPORT_STATUS_COLORS } from '../utils/constants';
import {
  formatDate,
  formatDateTime,
  formatMetricValue,
  formatPercent,
  formatRelative,
  humanize,
  metricLabel,
} from '../utils/formatters';

function adherenceColor(rate) {
  if (rate >= 80) return 'success';
  if (rate >= 50) return 'warning';
  return 'error';
}

export default function DashboardPage() {
  useDocumentTitle('Dashboard');
  const navigate = useNavigate();
  const { user } = useAuth();

  const summaryQuery = useQuery({ queryKey: queryKeys.dashboard, queryFn: dashboardApi.getSummary });
  const hrTrend = useQuery({ queryKey: queryKeys.trends('HEART_RATE', 14), queryFn: () => analyticsApi.getTrends('HEART_RATE', 14) });
  const adherenceQuery = useQuery({ queryKey: queryKeys.adherence(30), queryFn: () => medicationsApi.getAdherence(30) });

  const summary = summaryQuery.data;
  const loading = summaryQuery.isLoading;
  const adherence = summary?.adherenceRate ?? 0;
  const next = summary?.nextAppointment;

  return (
    <Box>
      <PageHeader
        title={`Hello, ${user?.fullName?.split(' ')[0] || 'there'} 👋`}
        subtitle="Here is a summary of your health today."
        actions={
          <Button variant="contained" onClick={() => navigate('/chat')}>
            Ask AI Assistant
          </Button>
        }
      />

      {summaryQuery.isError && (
        <Box sx={{ mb: 2 }}>
          <ErrorState error={summaryQuery.error} onRetry={summaryQuery.refetch} title="Could not load dashboard" />
        </Box>
      )}

      <Grid container spacing={2.5}>
        <Grid item xs={12} sm={6} lg={3}>
          <StatCard title="Upcoming appointments" value={summary?.upcomingAppointments ?? 0} icon={<EventOutlinedIcon />} loading={loading} onClick={() => navigate('/appointments')} />
        </Grid>
        <Grid item xs={12} sm={6} lg={3}>
          <StatCard title="Active medications" value={summary?.activeMedications ?? 0} icon={<MedicationOutlinedIcon />} color="secondary" loading={loading} onClick={() => navigate('/medications')} />
        </Grid>
        <Grid item xs={12} sm={6} lg={3}>
          <StatCard title="Medical reports" value={summary?.reportsCount ?? 0} icon={<DescriptionOutlinedIcon />} color="info" loading={loading} onClick={() => navigate('/reports')} />
        </Grid>
        <Grid item xs={12} sm={6} lg={3}>
          <StatCard title="Adherence (30d)" value={formatPercent(adherence)} icon={<FavoriteBorderIcon />} color={adherenceColor(adherence)} loading={loading} />
        </Grid>

        <Grid item xs={12} md={6}>
          <Card sx={{ height: '100%' }}>
            <CardHeader title="Next appointment" titleTypographyProps={{ variant: 'h6' }} />
            <CardContent sx={{ pt: 0 }}>
              {next ? (
                <Stack spacing={1}>
                  <Typography variant="h6">{next.doctorName}</Typography>
                  <Typography color="text.secondary">{next.specialty}</Typography>
                  <Stack direction="row" spacing={1} sx={{ alignItems: 'center', flexWrap: 'wrap' }}>
                    <Chip icon={<EventOutlinedIcon />} label={formatDateTime(next.startTime)} />
                    <Chip
                      icon={next.type === 'VIDEO' ? <VideocamOutlinedIcon /> : <PlaceOutlinedIcon />}
                      label={humanize(next.type)}
                      variant="outlined"
                    />
                  </Stack>
                  {next.reason && <Typography variant="body2">Reason: {next.reason}</Typography>}
                  <Typography variant="caption" color="text.secondary">
                    {formatRelative(next.startTime)}
                  </Typography>
                </Stack>
              ) : (
                <EmptyState compact title="No upcoming appointments" actionLabel="Book now" onAction={() => navigate('/appointments')} />
              )}
            </CardContent>
          </Card>
        </Grid>

        <Grid item xs={12} md={6}>
          <Card sx={{ height: '100%' }}>
            <CardHeader title="Medication adherence" subheader="Last 30 days" titleTypographyProps={{ variant: 'h6' }} />
            <CardContent sx={{ pt: 0 }}>
              <Stack direction="row" spacing={2} sx={{ alignItems: 'center', mb: 1 }}>
                <Box sx={{ flexGrow: 1 }}>
                  <LinearProgress
                    variant="determinate"
                    value={Math.min(100, adherence)}
                    color={adherenceColor(adherence)}
                    aria-label="Medication adherence rate"
                  />
                </Box>
                <Typography variant="h6">{formatPercent(adherence)}</Typography>
              </Stack>
              {adherenceQuery.data?.daily?.length ? (
                <MiniAreaChart data={adherenceQuery.data.daily} dataKey="rate" ariaLabel="Daily adherence trend" height={100} />
              ) : (
                <Typography variant="body2" color="text.secondary">
                  Log doses on the Medications page to see your trend.
                </Typography>
              )}
            </CardContent>
          </Card>
        </Grid>

        <Grid item xs={12} md={6}>
          <Card sx={{ height: '100%' }}>
            <CardHeader title="Latest vitals" titleTypographyProps={{ variant: 'h6' }} action={<Button onClick={() => navigate('/analytics')}>View all</Button>} />
            <CardContent sx={{ pt: 0 }}>
              {summary?.latestMetrics?.length ? (
                <Grid container spacing={1.5}>
                  {summary.latestMetrics.map((m) => (
                    <Grid item xs={6} sm={4} key={m.id || m.metricType}>
                      <Box sx={{ p: 1.5, borderRadius: 2, border: 1, borderColor: 'divider' }}>
                        <Typography variant="caption" color="text.secondary">
                          {metricLabel(m.metricType)}
                        </Typography>
                        <Typography variant="h6">
                          {formatMetricValue(m.metricType, m.value, m.secondaryValue)}{' '}
                          <Typography component="span" variant="caption" color="text.secondary">
                            {m.unit}
                          </Typography>
                        </Typography>
                      </Box>
                    </Grid>
                  ))}
                </Grid>
              ) : (
                <EmptyState compact title="No vitals recorded" description="Log your first reading on Health Analytics." />
              )}
              {hrTrend.data?.points?.length > 0 && (
                <Box sx={{ mt: 2 }}>
                  <Typography variant="subtitle2" gutterBottom>
                    Heart rate · 14 days
                  </Typography>
                  <MiniAreaChart data={hrTrend.data.points} color="#d64545" ariaLabel="Heart rate trend for 14 days" />
                </Box>
              )}
            </CardContent>
          </Card>
        </Grid>

        <Grid item xs={12} md={6}>
          <Card sx={{ height: '100%' }}>
            <CardHeader title="Recent reports" titleTypographyProps={{ variant: 'h6' }} action={<Button onClick={() => navigate('/reports')}>Manage</Button>} />
            <CardContent sx={{ pt: 0 }}>
              {summary?.recentReports?.length ? (
                <List dense disablePadding>
                  {summary.recentReports.map((r) => (
                    <ListItem key={r.id} disableGutters secondaryAction={<Chip size="small" label={humanize(r.status)} color={REPORT_STATUS_COLORS[r.status] || 'default'} />}>
                      <ListItemIcon sx={{ minWidth: 36 }}>
                        <DescriptionOutlinedIcon color="action" />
                      </ListItemIcon>
                      <ListItemText primary={r.title} secondary={`${humanize(r.reportType)} · ${formatDate(r.reportDate || r.uploadedAt)}`} />
                    </ListItem>
                  ))}
                </List>
              ) : (
                <EmptyState compact title="No reports yet" actionLabel="Upload a report" onAction={() => navigate('/reports')} />
              )}
            </CardContent>
          </Card>
        </Grid>
      </Grid>
    </Box>
  );
}
