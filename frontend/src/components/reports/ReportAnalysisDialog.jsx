// Dialog showing the AI analysis of a report: summary, risk level, findings,
// abnormal values table and recommendations.
import {
  Alert,
  Box,
  Button,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  List,
  ListItem,
  ListItemIcon,
  ListItemText,
  Stack,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TableRow,
  Typography,
  useMediaQuery,
} from '@mui/material';
import { useTheme } from '@mui/material/styles';
import CheckCircleOutlineIcon from '@mui/icons-material/CheckCircleOutline';
import TipsAndUpdatesOutlinedIcon from '@mui/icons-material/TipsAndUpdatesOutlined';
import LoadingState from '../common/LoadingState';
import ErrorState from '../common/ErrorState';
import { MEDICAL_DISCLAIMER, RISK_LEVEL_COLORS } from '../../utils/constants';
import { formatDateTime, humanize } from '../../utils/formatters';

const severityColor = (s = '') => {
  const v = s.toUpperCase();
  if (['HIGH', 'CRITICAL', 'SEVERE'].includes(v)) return 'error';
  if (['MEDIUM', 'MODERATE'].includes(v)) return 'warning';
  return 'info';
};

export default function ReportAnalysisDialog({ open, report, analysis, loading, error, onClose, onReanalyze }) {
  const theme = useTheme();
  const fullScreen = useMediaQuery(theme.breakpoints.down('sm'));

  return (
    <Dialog open={open} onClose={onClose} fullWidth maxWidth="md" fullScreen={fullScreen} aria-labelledby="analysis-title">
      <DialogTitle id="analysis-title">AI analysis{report ? ` · ${report.title}` : ''}</DialogTitle>
      <DialogContent dividers>
        {loading && <LoadingState label="Analyzing report with AI… this can take a moment" />}
        {!loading && error && <ErrorState error={error} onRetry={onReanalyze} />}
        {!loading && !error && analysis && (
          <Stack spacing={3}>
            <Stack direction="row" spacing={1} sx={{ alignItems: 'center', flexWrap: 'wrap' }}>
              <Typography variant="subtitle1">Risk level:</Typography>
              <Chip label={humanize(analysis.riskLevel)} color={RISK_LEVEL_COLORS[analysis.riskLevel] || 'default'} />
              <Typography variant="caption" color="text.secondary" sx={{ ml: 'auto' }}>
                Generated {formatDateTime(analysis.createdAt)}
              </Typography>
            </Stack>

            <Box>
              <Typography variant="h6" gutterBottom>
                Summary
              </Typography>
              <Typography sx={{ whiteSpace: 'pre-line' }}>{analysis.summary}</Typography>
            </Box>

            {analysis.findings?.length > 0 && (
              <Box>
                <Typography variant="h6">Key findings</Typography>
                <List dense>
                  {analysis.findings.map((f, i) => (
                    <ListItem key={i} disableGutters>
                      <ListItemIcon sx={{ minWidth: 32 }}>
                        <CheckCircleOutlineIcon color="primary" fontSize="small" />
                      </ListItemIcon>
                      <ListItemText primary={f} />
                    </ListItem>
                  ))}
                </List>
              </Box>
            )}

            <Box>
              <Typography variant="h6" gutterBottom>
                Abnormal values
              </Typography>
              {analysis.abnormalValues?.length ? (
                <TableContainer sx={{ border: 1, borderColor: 'divider', borderRadius: 2 }}>
                  <Table size="small" aria-label="Abnormal values">
                    <TableHead>
                      <TableRow>
                        <TableCell>Test</TableCell>
                        <TableCell>Value</TableCell>
                        <TableCell>Reference range</TableCell>
                        <TableCell>Severity</TableCell>
                      </TableRow>
                    </TableHead>
                    <TableBody>
                      {analysis.abnormalValues.map((v, i) => (
                        <TableRow key={`${v.name}-${i}`}>
                          <TableCell>{v.name}</TableCell>
                          <TableCell>{v.value}</TableCell>
                          <TableCell>{v.referenceRange || '—'}</TableCell>
                          <TableCell>
                            <Chip size="small" label={humanize(v.severity)} color={severityColor(v.severity)} />
                          </TableCell>
                        </TableRow>
                      ))}
                    </TableBody>
                  </Table>
                </TableContainer>
              ) : (
                <Typography color="text.secondary">No abnormal values detected.</Typography>
              )}
            </Box>

            {analysis.recommendations?.length > 0 && (
              <Box>
                <Typography variant="h6">Recommendations</Typography>
                <List dense>
                  {analysis.recommendations.map((r, i) => (
                    <ListItem key={i} disableGutters>
                      <ListItemIcon sx={{ minWidth: 32 }}>
                        <TipsAndUpdatesOutlinedIcon color="secondary" fontSize="small" />
                      </ListItemIcon>
                      <ListItemText primary={r} />
                    </ListItem>
                  ))}
                </List>
              </Box>
            )}

            <Alert severity="info">{MEDICAL_DISCLAIMER}</Alert>
          </Stack>
        )}
      </DialogContent>
      <DialogActions>
        {onReanalyze && (
          <Button onClick={onReanalyze} disabled={loading}>
            Re-analyze
          </Button>
        )}
        <Button variant="contained" onClick={onClose}>
          Close
        </Button>
      </DialogActions>
    </Dialog>
  );
}
