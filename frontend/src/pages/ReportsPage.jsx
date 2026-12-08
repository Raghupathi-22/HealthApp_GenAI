// Medical reports page: upload (drag & drop + progress), list with status chips,
// delete with confirmation and AI analysis dialog. Polls while reports are processing.
import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Box,
  Button,
  Card,
  CardHeader,
  Chip,
  IconButton,
  List,
  ListItem,
  ListItemIcon,
  ListItemText,
  Stack,
  Tooltip,
  Divider,
} from '@mui/material';
import DescriptionOutlinedIcon from '@mui/icons-material/DescriptionOutlined';
import ImageOutlinedIcon from '@mui/icons-material/ImageOutlined';
import DeleteOutlineIcon from '@mui/icons-material/DeleteOutline';
import AutoAwesomeOutlinedIcon from '@mui/icons-material/AutoAwesomeOutlined';
import { reportsApi } from '../api/reportsApi';
import PageHeader from '../components/common/PageHeader';
import LoadingState from '../components/common/LoadingState';
import EmptyState from '../components/common/EmptyState';
import ErrorState from '../components/common/ErrorState';
import ConfirmDialog from '../components/common/ConfirmDialog';
import UploadReportCard from '../components/reports/UploadReportCard';
import ReportAnalysisDialog from '../components/reports/ReportAnalysisDialog';
import { queryKeys } from '../hooks/queryKeys';
import { useNotify } from '../hooks/useNotify';
import { useDocumentTitle } from '../hooks/useDocumentTitle';
import { REPORT_STATUS_COLORS } from '../utils/constants';
import { formatDate, formatFileSize, humanize } from '../utils/formatters';

const PENDING_STATUSES = ['UPLOADED', 'PROCESSING'];

export default function ReportsPage() {
  useDocumentTitle('Medical Reports');
  const queryClient = useQueryClient();
  const notify = useNotify();
  const [progress, setProgress] = useState(0);
  const [toDelete, setToDelete] = useState(null);
  const [analysisState, setAnalysisState] = useState({ open: false, report: null, data: null, loading: false, error: null });

  const reportsQuery = useQuery({
    queryKey: queryKeys.reports,
    queryFn: reportsApi.list,
    // Poll every 5s while any report is still being indexed by the AI service.
    refetchInterval: (query) =>
      query.state.data?.some((r) => PENDING_STATUSES.includes(r.status)) ? 5000 : false,
  });

  const uploadMutation = useMutation({
    mutationFn: (payload) => reportsApi.upload(payload, setProgress),
    onMutate: () => setProgress(0),
    onSuccess: (report) => {
      notify.success(`"${report.title}" uploaded`);
      queryClient.invalidateQueries({ queryKey: queryKeys.reports });
      queryClient.invalidateQueries({ queryKey: queryKeys.dashboard });
    },
    onError: (err) => notify.error(err, 'Upload failed'),
  });

  const deleteMutation = useMutation({
    mutationFn: (id) => reportsApi.remove(id),
    onSuccess: () => {
      notify.success('Report deleted');
      setToDelete(null);
      queryClient.invalidateQueries({ queryKey: queryKeys.reports });
      queryClient.invalidateQueries({ queryKey: queryKeys.dashboard });
    },
    onError: (err) => notify.error(err, 'Delete failed'),
  });

  const handleUpload = async (payload) => {
    try {
      await uploadMutation.mutateAsync(payload);
      return true;
    } catch {
      return false;
    }
  };

  /** Shows an existing analysis if present, otherwise (or when forced) triggers a new one. */
  const openAnalysis = async (report, force = false) => {
    setAnalysisState({ open: true, report, data: null, loading: true, error: null });
    try {
      let data = null;
      if (!force) {
        try {
          data = await reportsApi.getAnalysis(report.id);
        } catch (err) {
          if (err?.response?.status !== 404) throw err;
        }
      }
      if (!data) data = await reportsApi.analyze(report.id);
      setAnalysisState({ open: true, report, data, loading: false, error: null });
    } catch (error) {
      setAnalysisState({ open: true, report, data: null, loading: false, error });
    }
  };

  const reports = reportsQuery.data || [];

  return (
    <Box>
      <PageHeader title="Medical Reports" subtitle="Upload lab results, imaging and prescriptions for AI-powered insights." />
      <Stack spacing={3}>
        <UploadReportCard onUpload={handleUpload} uploading={uploadMutation.isPending} progress={progress} />

        <Card>
          <CardHeader title="Your reports" titleTypographyProps={{ variant: 'h6' }} subheader={`${reports.length} total`} />
          <Divider />
          {reportsQuery.isLoading && <Box sx={{ p: 2 }}><LoadingState variant="skeleton" /></Box>}
          {reportsQuery.isError && <Box sx={{ p: 2 }}><ErrorState error={reportsQuery.error} onRetry={reportsQuery.refetch} /></Box>}
          {reportsQuery.isSuccess && reports.length === 0 && (
            <EmptyState title="No reports uploaded" description="Upload your first medical report to get an AI summary." />
          )}
          {reports.length > 0 && (
            <List aria-label="Medical reports">
              {reports.map((r) => (
                <ListItem
                  key={r.id}
                  divider
                  sx={{ flexWrap: { xs: 'wrap', sm: 'nowrap' }, gap: 1 }}
                >
                  <ListItemIcon sx={{ minWidth: 40 }}>
                    {r.contentType?.startsWith('image/') ? <ImageOutlinedIcon color="primary" /> : <DescriptionOutlinedIcon color="primary" />}
                  </ListItemIcon>
                  <ListItemText
                    primary={r.title}
                    secondary={`${humanize(r.reportType)} · ${formatDate(r.reportDate || r.uploadedAt)} · ${r.fileName || ''} ${r.fileSize ? `(${formatFileSize(r.fileSize)})` : ''}`}
                    sx={{ minWidth: 0 }}
                    primaryTypographyProps={{ noWrap: true }}
                    secondaryTypographyProps={{ noWrap: true }}
                  />
                  <Stack direction="row" spacing={1} sx={{ alignItems: 'center', ml: 'auto' }}>
                    <Chip size="small" label={humanize(r.status)} color={REPORT_STATUS_COLORS[r.status] || 'default'} />
                    <Button
                      size="small"
                      variant="outlined"
                      startIcon={<AutoAwesomeOutlinedIcon />}
                      onClick={() => openAnalysis(r)}
                      disabled={r.status !== 'INDEXED'}
                      aria-label={`Analyze ${r.title}`}
                    >
                      Analyze
                    </Button>
                    <Tooltip title="Delete report">
                      <IconButton aria-label={`Delete ${r.title}`} onClick={() => setToDelete(r)}>
                        <DeleteOutlineIcon />
                      </IconButton>
                    </Tooltip>
                  </Stack>
                </ListItem>
              ))}
            </List>
          )}
        </Card>
      </Stack>

      <ReportAnalysisDialog
        open={analysisState.open}
        report={analysisState.report}
        analysis={analysisState.data}
        loading={analysisState.loading}
        error={analysisState.error}
        onClose={() => setAnalysisState((s) => ({ ...s, open: false }))}
        onReanalyze={() => analysisState.report && openAnalysis(analysisState.report, true)}
      />

      <ConfirmDialog
        open={Boolean(toDelete)}
        title="Delete report?"
        message={`"${toDelete?.title}" and its AI index will be permanently removed.`}
        confirmLabel="Delete"
        loading={deleteMutation.isPending}
        onConfirm={() => deleteMutation.mutate(toDelete.id)}
        onClose={() => setToDelete(null)}
      />
    </Box>
  );
}
