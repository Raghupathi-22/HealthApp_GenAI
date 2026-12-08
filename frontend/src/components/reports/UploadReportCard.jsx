// Drag & drop upload card for medical reports: file validation (type/size),
// title / report type / date inputs and a live upload progress bar.
import { useRef, useState } from 'react';
import {
  Box,
  Button,
  Card,
  CardContent,
  CardHeader,
  Grid,
  LinearProgress,
  MenuItem,
  Stack,
  TextField,
  Typography,
} from '@mui/material';
import { alpha } from '@mui/material/styles';
import CloudUploadOutlinedIcon from '@mui/icons-material/CloudUploadOutlined';
import InsertDriveFileOutlinedIcon from '@mui/icons-material/InsertDriveFileOutlined';
import { ALLOWED_UPLOAD_TYPES, MAX_UPLOAD_BYTES, REPORT_TYPES } from '../../utils/constants';
import { formatFileSize } from '../../utils/formatters';

function validateFile(file) {
  if (!file) return 'Please choose a file';
  if (!ALLOWED_UPLOAD_TYPES.includes(file.type)) return 'Only PDF, PNG or JPG files are allowed';
  if (file.size > MAX_UPLOAD_BYTES) return 'File is larger than 10 MB';
  return '';
}

export default function UploadReportCard({ onUpload, uploading, progress }) {
  const inputRef = useRef(null);
  const [file, setFile] = useState(null);
  const [dragOver, setDragOver] = useState(false);
  const [title, setTitle] = useState('');
  const [reportType, setReportType] = useState('LAB');
  const [reportDate, setReportDate] = useState('');
  const [error, setError] = useState('');

  const selectFile = (f) => {
    const msg = validateFile(f);
    setError(msg);
    if (!msg) {
      setFile(f);
      if (!title) setTitle(f.name.replace(/\.[^.]+$/, ''));
    }
  };

  const handleDrop = (e) => {
    e.preventDefault();
    setDragOver(false);
    const f = e.dataTransfer.files?.[0];
    if (f) selectFile(f);
  };

  const reset = () => {
    setFile(null);
    setTitle('');
    setReportDate('');
    setReportType('LAB');
    setError('');
    if (inputRef.current) inputRef.current.value = '';
  };

  const handleSubmit = async (e) => {
    e.preventDefault();
    const msg = validateFile(file) || (!title.trim() ? 'Title is required' : '');
    if (msg) {
      setError(msg);
      return;
    }
    const ok = await onUpload({ file, title: title.trim(), reportType, reportDate: reportDate || undefined });
    if (ok) reset();
  };

  return (
    <Card>
      <CardHeader title="Upload a report" subheader="PDF, PNG or JPG up to 10 MB" titleTypographyProps={{ variant: 'h6' }} />
      <CardContent component="form" onSubmit={handleSubmit} noValidate sx={{ pt: 0 }}>
        <Box
          role="button"
          tabIndex={0}
          aria-label="Drop a file here or press Enter to browse"
          onClick={() => inputRef.current?.click()}
          onKeyDown={(e) => (e.key === 'Enter' || e.key === ' ') && inputRef.current?.click()}
          onDragOver={(e) => {
            e.preventDefault();
            setDragOver(true);
          }}
          onDragLeave={() => setDragOver(false)}
          onDrop={handleDrop}
          sx={(t) => ({
            border: `2px dashed ${dragOver ? t.palette.primary.main : t.palette.divider}`,
            bgcolor: dragOver ? alpha(t.palette.primary.main, 0.06) : 'transparent',
            borderRadius: 3,
            p: 3,
            textAlign: 'center',
            cursor: 'pointer',
            transition: 'all .2s',
            '&:hover, &:focus-visible': { borderColor: 'primary.main', outline: 'none' },
          })}
        >
          <input
            ref={inputRef}
            type="file"
            hidden
            accept=".pdf,.png,.jpg,.jpeg,application/pdf,image/png,image/jpeg"
            data-testid="report-file-input"
            onChange={(e) => e.target.files?.[0] && selectFile(e.target.files[0])}
          />
          {file ? (
            <Stack direction="row" spacing={1} sx={{ justifyContent: 'center', alignItems: 'center' }}>
              <InsertDriveFileOutlinedIcon color="primary" />
              <Typography>
                {file.name} <Typography component="span" color="text.secondary">({formatFileSize(file.size)})</Typography>
              </Typography>
            </Stack>
          ) : (
            <>
              <CloudUploadOutlinedIcon color="primary" sx={{ fontSize: 40 }} aria-hidden="true" />
              <Typography>Drag & drop your report here, or click to browse</Typography>
            </>
          )}
        </Box>

        <Grid container spacing={2} sx={{ mt: 1 }}>
          <Grid item xs={12} md={5}>
            <TextField label="Title" value={title} onChange={(e) => setTitle(e.target.value)} required />
          </Grid>
          <Grid item xs={12} sm={6} md={3}>
            <TextField select label="Report type" value={reportType} onChange={(e) => setReportType(e.target.value)}>
              {REPORT_TYPES.map((t) => (
                <MenuItem key={t.value} value={t.value}>
                  {t.label}
                </MenuItem>
              ))}
            </TextField>
          </Grid>
          <Grid item xs={12} sm={6} md={4}>
            <TextField
              label="Report date"
              type="date"
              value={reportDate}
              onChange={(e) => setReportDate(e.target.value)}
              InputLabelProps={{ shrink: true }}
            />
          </Grid>
        </Grid>

        {error && (
          <Typography color="error" variant="body2" sx={{ mt: 1 }} role="alert">
            {error}
          </Typography>
        )}

        {uploading && (
          <Box sx={{ mt: 2 }}>
            <LinearProgress variant="determinate" value={progress} aria-label="Upload progress" />
            <Typography variant="caption" color="text.secondary">
              Uploading… {progress}%
            </Typography>
          </Box>
        )}

        <Stack direction="row" spacing={1} sx={{ mt: 2, justifyContent: 'flex-end' }}>
          <Button onClick={reset} disabled={uploading}>
            Clear
          </Button>
          <Button type="submit" variant="contained" disabled={uploading || !file}>
            Upload
          </Button>
        </Stack>
      </CardContent>
    </Card>
  );
}
