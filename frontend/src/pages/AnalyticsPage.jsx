// Health analytics: overview cards (latest/avg with status colors), metric trend chart
// (dual line for blood pressure, area chart otherwise), log-reading dialog and
// appointments-by-month bar chart.
import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Box,
  Button,
  Card,
  CardContent,
  CardHeader,
  Chip,
  Grid,
  MenuItem,
  Stack,
  TextField,
  ToggleButton,
  ToggleButtonGroup,
  Typography,
} from '@mui/material';
import { alpha, useTheme } from '@mui/material/styles';
import AddIcon from '@mui/icons-material/Add';
import TrendingUpIcon from '@mui/icons-material/TrendingUp';
import TrendingDownIcon from '@mui/icons-material/TrendingDown';
import TrendingFlatIcon from '@mui/icons-material/TrendingFlat';
import {
  Area,
  AreaChart,
  Bar,
  BarChart,
  CartesianGrid,
  Legend,
  Line,
  LineChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts';
import { analyticsApi } from '../api/analyticsApi';
import { metricsApi } from '../api/metricsApi';
import PageHeader from '../components/common/PageHeader';
import LoadingState from '../components/common/LoadingState';
import EmptyState from '../components/common/EmptyState';
import ErrorState from '../components/common/ErrorState';
import LogMetricDialog from '../components/analytics/LogMetricDialog';
import { queryKeys } from '../hooks/queryKeys';
import { useNotify } from '../hooks/useNotify';
import { useDocumentTitle } from '../hooks/useDocumentTitle';
import { METRIC_STATUS_COLORS, METRIC_TYPES } from '../utils/constants';
import { formatDate, formatMetricValue, formatPercent, humanize, metricLabel } from '../utils/formatters';

const TREND_ICONS = { UP: TrendingUpIcon, DOWN: TrendingDownIcon, STABLE: TrendingFlatIcon };
const RANGE_OPTIONS = [7, 30, 90];

function TrendChart({ data, isBP }) {
  const theme = useTheme();
  const axisProps = { fontSize: 12, stroke: theme.palette.text.secondary };
  const tooltipStyle = { background: theme.palette.background.paper, border: `1px solid ${theme.palette.divider}`, borderRadius: 8 };

  if (isBP) {
    return (
      <ResponsiveContainer width="100%" height="100%">
        <LineChart data={data} margin={{ top: 8, right: 16, left: -8, bottom: 0 }}>
          <CartesianGrid strokeDasharray="3 3" stroke={theme.palette.divider} />
          <XAxis dataKey="date" tickFormatter={(d) => formatDate(d, 'MMM D')} {...axisProps} />
          <YAxis {...axisProps} domain={['dataMin - 10', 'dataMax + 10']} />
          <Tooltip labelFormatter={(d) => formatDate(d)} contentStyle={tooltipStyle} />
          <Legend />
          <Line type="monotone" dataKey="value" name="Systolic" stroke={theme.palette.error.main} strokeWidth={2} dot={false} />
          <Line type="monotone" dataKey="secondaryValue" name="Diastolic" stroke={theme.palette.primary.main} strokeWidth={2} dot={false} />
        </LineChart>
      </ResponsiveContainer>
    );
  }
  return (
    <ResponsiveContainer width="100%" height="100%">
      <AreaChart data={data} margin={{ top: 8, right: 16, left: -8, bottom: 0 }}>
        <defs>
          <linearGradient id="trendFill" x1="0" y1="0" x2="0" y2="1">
            <stop offset="5%" stopColor={theme.palette.primary.main} stopOpacity={0.3} />
            <stop offset="95%" stopColor={theme.palette.primary.main} stopOpacity={0} />
          </linearGradient>
        </defs>
        <CartesianGrid strokeDasharray="3 3" stroke={theme.palette.divider} />
        <XAxis dataKey="date" tickFormatter={(d) => formatDate(d, 'MMM D')} {...axisProps} />
        <YAxis {...axisProps} domain={['auto', 'auto']} />
        <Tooltip labelFormatter={(d) => formatDate(d)} contentStyle={tooltipStyle} />
        <Area type="monotone" dataKey="value" name="Value" stroke={theme.palette.primary.main} strokeWidth={2} fill="url(#trendFill)" />
      </AreaChart>
    </ResponsiveContainer>
  );
}

export default function AnalyticsPage() {
  useDocumentTitle('Health Analytics');
  const theme = useTheme();
  const queryClient = useQueryClient();
  const notify = useNotify();
  const [metricType, setMetricType] = useState('BLOOD_PRESSURE');
  const [days, setDays] = useState(30);
  const [logOpen, setLogOpen] = useState(false);

  const overviewQuery = useQuery({ queryKey: queryKeys.overview, queryFn: analyticsApi.getOverview });
  const trendQuery = useQuery({ queryKey: queryKeys.trends(metricType, days), queryFn: () => analyticsApi.getTrends(metricType, days) });

  const logMutation = useMutation({
    mutationFn: metricsApi.create,
    onSuccess: (_, vars) => {
      notify.success(`${metricLabel(vars.metricType)} reading saved`);
      setLogOpen(false);
      queryClient.invalidateQueries({ queryKey: ['analytics'] });
      queryClient.invalidateQueries({ queryKey: ['health-metrics'] });
      queryClient.invalidateQueries({ queryKey: queryKeys.dashboard });
    },
    onError: (err) => notify.error(err),
  });

  const overview = overviewQuery.data;
  const trend = trendQuery.data;
  const isBP = metricType === 'BLOOD_PRESSURE';
  const TrendIcon = TREND_ICONS[trend?.trend] || TrendingFlatIcon;

  return (
    <Box>
      <PageHeader
        title="Health Analytics"
        subtitle="Visualize your vitals and spot trends over time."
        actions={
          <Button variant="contained" startIcon={<AddIcon />} onClick={() => setLogOpen(true)}>
            Log reading
          </Button>
        }
      />

      {overviewQuery.isError && (
        <Box sx={{ mb: 2 }}>
          <ErrorState error={overviewQuery.error} onRetry={overviewQuery.refetch} />
        </Box>
      )}

      <Grid container spacing={2} sx={{ mb: 1 }}>
        {overviewQuery.isLoading &&
          Array.from({ length: 4 }).map((_, i) => (
            <Grid item xs={6} md={3} key={i}>
              <LoadingState variant="skeleton" rows={1} />
            </Grid>
          ))}
        {overview?.metrics?.map((m) => {
          const color = METRIC_STATUS_COLORS[m.status] || 'primary';
          return (
            <Grid item xs={6} sm={4} md={3} key={m.metricType}>
              <Card
                onClick={() => setMetricType(m.metricType)}
                sx={(t) => ({
                  cursor: 'pointer',
                  height: '100%',
                  borderLeft: `4px solid ${t.palette[color].main}`,
                  bgcolor: m.metricType === metricType ? alpha(t.palette.primary.main, 0.06) : undefined,
                })}
                role="button"
                tabIndex={0}
                aria-label={`Show ${metricLabel(m.metricType)} trend`}
                onKeyDown={(e) => e.key === 'Enter' && setMetricType(m.metricType)}
              >
                <CardContent>
                  <Stack direction="row" sx={{ justifyContent: 'space-between', alignItems: 'center' }}>
                    <Typography variant="body2" color="text.secondary" noWrap>
                      {metricLabel(m.metricType)}
                    </Typography>
                    <Chip size="small" label={humanize(m.status)} color={color} />
                  </Stack>
                  <Typography variant="h5" sx={{ mt: 1 }}>
                    {typeof m.latest === 'object' && m.latest !== null
                      ? formatMetricValue(m.metricType, m.latest.value, m.latest.secondaryValue)
                      : formatMetricValue(m.metricType, m.latest)}{' '}
                    <Typography component="span" variant="caption" color="text.secondary">
                      {m.unit}
                    </Typography>
                  </Typography>
                  <Typography variant="caption" color="text.secondary">
                    7-day avg: {formatMetricValue(m.metricType, m.average7d)}
                  </Typography>
                </CardContent>
              </Card>
            </Grid>
          );
        })}
      </Grid>

      <Grid container spacing={2.5} sx={{ mt: 0.5 }}>
        <Grid item xs={12} lg={8}>
          <Card>
            <CardHeader
              title={`${metricLabel(metricType)} trend`}
              titleTypographyProps={{ variant: 'h6' }}
              action={
                <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1} sx={{ pt: 1, pr: 1 }}>
                  <TextField select size="small" label="Metric" value={metricType} onChange={(e) => setMetricType(e.target.value)} sx={{ minWidth: 170 }}>
                    {METRIC_TYPES.map((m) => (
                      <MenuItem key={m.value} value={m.value}>
                        {m.label}
                      </MenuItem>
                    ))}
                  </TextField>
                  <ToggleButtonGroup size="small" exclusive value={days} onChange={(_, v) => v && setDays(v)} aria-label="Date range">
                    {RANGE_OPTIONS.map((d) => (
                      <ToggleButton key={d} value={d} aria-label={`Last ${d} days`}>
                        {d}d
                      </ToggleButton>
                    ))}
                  </ToggleButtonGroup>
                </Stack>
              }
              sx={{ flexWrap: 'wrap', '& .MuiCardHeader-action': { m: 0 } }}
            />
            <CardContent sx={{ pt: 0 }}>
              {trendQuery.isLoading && <LoadingState />}
              {trendQuery.isError && <ErrorState error={trendQuery.error} onRetry={trendQuery.refetch} />}
              {trendQuery.isSuccess && !trend?.points?.length && (
                <EmptyState compact title="No readings in this period" actionLabel="Log a reading" onAction={() => setLogOpen(true)} />
              )}
              {trend?.points?.length > 0 && (
                <>
                  <Stack direction="row" spacing={1} useFlexGap sx={{ mb: 2, flexWrap: 'wrap' }}>
                    <Chip label={`Avg ${formatMetricValue(metricType, trend.average)} ${trend.unit || ''}`} />
                    <Chip variant="outlined" label={`Min ${formatMetricValue(metricType, trend.min)}`} />
                    <Chip variant="outlined" label={`Max ${formatMetricValue(metricType, trend.max)}`} />
                    <Chip icon={<TrendIcon />} color="info" variant="outlined" label={humanize(trend.trend)} />
                  </Stack>
                  <Box sx={{ height: { xs: 240, md: 320 } }} role="img" aria-label={`${metricLabel(metricType)} chart for the last ${days} days`}>
                    <TrendChart data={trend.points} isBP={isBP} />
                  </Box>
                </>
              )}
            </CardContent>
          </Card>
        </Grid>

        <Grid item xs={12} lg={4}>
          <Stack spacing={2.5}>
            <Card>
              <CardHeader title="Medication adherence" titleTypographyProps={{ variant: 'h6' }} />
              <CardContent sx={{ pt: 0 }}>
                <Typography variant="h3" color="secondary.main">
                  {formatPercent(overview?.adherenceRate)}
                </Typography>
              </CardContent>
            </Card>
            <Card>
              <CardHeader title="Appointments by month" titleTypographyProps={{ variant: 'h6' }} />
              <CardContent sx={{ pt: 0 }}>
                {overview?.appointmentsByMonth?.length ? (
                  <Box sx={{ height: 220 }} role="img" aria-label="Appointments per month bar chart">
                    <ResponsiveContainer width="100%" height="100%">
                      <BarChart data={overview.appointmentsByMonth} margin={{ top: 8, right: 8, left: -24, bottom: 0 }}>
                        <CartesianGrid strokeDasharray="3 3" stroke={theme.palette.divider} />
                        <XAxis dataKey="month" fontSize={12} stroke={theme.palette.text.secondary} />
                        <YAxis allowDecimals={false} fontSize={12} stroke={theme.palette.text.secondary} />
                        <Tooltip />
                        <Bar dataKey="count" name="Appointments" fill={theme.palette.primary.main} radius={[4, 4, 0, 0]} />
                      </BarChart>
                    </ResponsiveContainer>
                  </Box>
                ) : (
                  <Typography variant="body2" color="text.secondary">
                    No appointment history yet.
                  </Typography>
                )}
              </CardContent>
            </Card>
          </Stack>
        </Grid>
      </Grid>

      <LogMetricDialog
        open={logOpen}
        defaultType={metricType}
        loading={logMutation.isPending}
        onClose={() => setLogOpen(false)}
        onSubmit={(payload) => logMutation.mutate(payload)}
      />
    </Box>
  );
}
