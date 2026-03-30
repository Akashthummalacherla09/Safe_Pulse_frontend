package com.simats.safe_pulse;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageCapture;
import androidx.camera.core.ImageCaptureException;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import java.io.File;
import java.util.HashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class DocumentScannerActivity extends AppCompatActivity {

    private static final String TAG = "ScannerActivity";
    private static final int REQUEST_CODE_PERMISSIONS = 10;
    private static final String[] REQUIRED_PERMISSIONS = new String[]{Manifest.permission.CAMERA};

    private static final int PICK_IMAGE = 1002;
    private PreviewView viewFinder;
    private ImageCapture imageCapture;
    private ExecutorService cameraExecutor;
    private ProgressBar progressBar;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_document_scanner);

        viewFinder = findViewById(R.id.viewFinder);
        progressBar = findViewById(R.id.loading_scanner);
        ImageButton backBtn = findViewById(R.id.btn_back_scanner);
        View captureBtn = findViewById(R.id.image_capture_button);
        View galleryBtn = findViewById(R.id.image_gallery_button);

        backBtn.setOnClickListener(v -> finish());
        captureBtn.setOnClickListener(v -> takePhoto());
        galleryBtn.setOnClickListener(v -> openGallery());

        if (allPermissionsGranted()) {
            startCamera();
        } else {
            ActivityCompat.requestPermissions(this, REQUIRED_PERMISSIONS, REQUEST_CODE_PERMISSIONS);
        }

        cameraExecutor = Executors.newSingleThreadExecutor();
    }

    private void startCamera() {
        ListenableFuture<ProcessCameraProvider> cameraProviderFuture = ProcessCameraProvider.getInstance(this);

        cameraProviderFuture.addListener(() -> {
            try {
                ProcessCameraProvider cameraProvider = cameraProviderFuture.get();

                Preview preview = new Preview.Builder().build();
                preview.setSurfaceProvider(viewFinder.getSurfaceProvider());

                imageCapture = new ImageCapture.Builder().build();

                CameraSelector cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA;

                cameraProvider.unbindAll();
                cameraProvider.bindToLifecycle(this, cameraSelector, preview, imageCapture);

            } catch (ExecutionException | InterruptedException e) {
                Log.e(TAG, "Use case binding failed", e);
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private void openGallery() {
        Intent intent = new Intent(Intent.ACTION_PICK);
        intent.setType("image/*");
        startActivityForResult(intent, PICK_IMAGE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == PICK_IMAGE && resultCode == RESULT_OK && data != null) {
            android.net.Uri imageUri = data.getData();
            if (imageUri != null) {
                progressBar.setVisibility(View.VISIBLE);
                try {
                    InputImage image = InputImage.fromFilePath(this, imageUri);
                    processInputImage(image);
                } catch (Exception e) {
                    Log.e(TAG, "Failed to load image", e);
                    progressBar.setVisibility(View.GONE);
                }
            }
        }
    }

    private void takePhoto() {
        if (imageCapture == null) return;

        progressBar.setVisibility(View.VISIBLE);

        File photoFile = new File(getCacheDir(), "scan_" + System.currentTimeMillis() + ".jpg");

        ImageCapture.OutputFileOptions outputOptions = new ImageCapture.OutputFileOptions.Builder(photoFile).build();

        imageCapture.takePicture(outputOptions, ContextCompat.getMainExecutor(this), new ImageCapture.OnImageSavedCallback() {
            @Override
            public void onImageSaved(@NonNull ImageCapture.OutputFileResults outputFileResults) {
                Bitmap bitmap = BitmapFactory.decodeFile(photoFile.getAbsolutePath());
                processInputImage(InputImage.fromBitmap(bitmap, 0));
            }

            @Override
            public void onError(@NonNull ImageCaptureException exception) {
                Log.e(TAG, "Photo capture failed: " + exception.getMessage(), exception);
                progressBar.setVisibility(View.GONE);
                Toast.makeText(DocumentScannerActivity.this, "Capture failed", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void processInputImage(InputImage image) {
        TextRecognizer recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);

        recognizer.process(image)
                .addOnSuccessListener(visionText -> {
                    progressBar.setVisibility(View.GONE);
                    extractHealthData(visionText);
                })
                .addOnFailureListener(e -> {
                    progressBar.setVisibility(View.GONE);
                    Log.e(TAG, "OCR failed", e);
                    Toast.makeText(this, "OCR Failed", Toast.LENGTH_SHORT).show();
                });
    }

    private void extractHealthData(Text visionText) {
        HashMap<String, String> results = new HashMap<>();
        
        // Comprehensive Dictionary of Keywords and Aliases
        HashMap<String, String> mappings = new HashMap<>();
        mappings.put("systolic", "systolic|bp|blood pressure|high bp|systol");
        mappings.put("diastolic", "diastolic|low bp|diastol");
        mappings.put("cholesterol", "cholesterol|total chol|tc|chol");
        mappings.put("ldl", "ldl|low density");
        mappings.put("sugar", "sugar|glucose|diabetes|fbs|ppbs|hb1ac|sugar f|sugar p");
        mappings.put("creatinine", "creatinine|cr|serum cr|creat");
        mappings.put("urea", "urea|bun|blood urea");
        mappings.put("gfr", "gfr|egfr|glomerular|filtration|filtrat");
        mappings.put("alt", "alt|sgpt|gpt");
        mappings.put("ast", "ast|sgot|got");
        mappings.put("bilirubin", "bilirubin|bili|total bili|t.bili");
        mappings.put("albumin", "albumin|alb|serum alb");
        mappings.put("alp", "alp|alkaline|alk.phos");
        mappings.put("fev1", "fev1|forced expiratory");
        mappings.put("fvc", "fvc|vital capacity");
        mappings.put("ratio", "ratio|fev1/fvc|f.ratio");
        mappings.put("spo2", "spo2|oxygen|saturation|o2|sat");
        mappings.put("tumor_size", "tumor size|diameter|lesion|mass|size");
        mappings.put("score", "score|mmse|moca|cognitive|total score");
        mappings.put("age", "age|yr|years old");
        
        // 1. Map results from all lines using a sliding window context
        for (Text.TextBlock block : visionText.getTextBlocks()) {
            java.util.List<Text.Line> lines = block.getLines();
            for (int i = 0; i < lines.size(); i++) {
                String currentLine = lines.get(i).getText().toLowerCase();
                
                // Blood Pressure check (120/80)
                Pattern bpPattern = Pattern.compile("(\\d{2,3})\\s*/\\s*(\\d{2,3})");
                Matcher bpMatcher = bpPattern.matcher(currentLine);
                if (bpMatcher.find()) {
                    results.put("systolic", bpMatcher.group(1));
                    results.put("diastolic", bpMatcher.group(2));
                }

                // Check numeric values in current or NEXT line (for vertical tables)
                String nextLine = (i + 1 < lines.size()) ? lines.get(i+1).getText().toLowerCase() : "";
                String contextText = currentLine + " " + nextLine;

                for (String key : mappings.keySet()) {
                    if (results.containsKey(key)) continue;
                    String val = extractValueFromText(contextText, mappings.get(key));
                    if (!val.isEmpty()) results.put(key, val);
                }

                // Check for Options (Categorical data)
                checkOptions(contextText, results);
            }
        }
        
        // 2. Global fallback for anything missed
        String fullText = visionText.getText().toLowerCase();
        for (String key : mappings.keySet()) {
            if (!results.containsKey(key)) {
                String val = extractValueFromText(fullText, mappings.get(key));
                if (!val.isEmpty()) results.put(key, val);
            }
        }

        if (results.isEmpty()) {
            Toast.makeText(this, "No data found. Please ensure report is clear.", Toast.LENGTH_LONG).show();
            return;
        }

        Intent data = new Intent();
        data.putExtra("EXTRACTED_DATA", results);
        setResult(RESULT_OK, data);
        finish();
    }

    private void checkOptions(String text, HashMap<String, String> results) {
        // Included 'trace', 'nil', 'none', 'neg', 'high', 'low', 'moderate'
        String optPatterns = "normal|abnormal|absent|present|positive|negative|yes|no|low|intermediate|high|grade i|grade ii|grade iii|trace|nil|none|neg|moderate|\\+|\\-";
        
        if (text.contains("ecg") || text.contains("ekg")) {
            String opt = findInText(text, optPatterns);
            if (!opt.isEmpty()) results.put("ecg_result", opt);
        }
        
        // Comprehensive check for Urine Protein
        if (text.contains("protein") || text.contains("albuminuria") || text.contains("urine p") || text.contains("prot") || text.contains("alb")) {
            String opt = findInText(text, optPatterns);
            if (!opt.isEmpty()) {
                // User requirement: "+" or "High" -> Present, "-" or "Low" -> Absent
                if (opt.contains("+") || opt.contains("present") || opt.contains("positive") || opt.contains("trace") || opt.contains("high")) {
                    results.put("protein_result", "present");
                } 
                else if (opt.contains("-") || opt.contains("absent") || opt.contains("negative") || opt.contains("nil") || opt.contains("none") || opt.contains("neg") || opt.contains("low")) {
                    results.put("protein_result", "absent");
                }
            }
        }

        // Alzheimer's Clinical Result: "moderate" -> MCI, "normal" -> Normal
        if (text.contains("clinical") || text.contains("assessment") || text.contains("result")) {
            String opt = findInText(text, optPatterns);
            if (!opt.isEmpty()) {
                if (opt.contains("moderate")) results.put("clinical_result", "mci");
                else if (opt.contains("normal")) results.put("clinical_result", "normal");
            }
        }
        
        if (text.contains("smoking") || text.contains("tobacco") || text.contains("smoker")) {
            String opt = findInText(text, optPatterns);
            if (!opt.isEmpty()) results.put("smoking_result", opt);
        }
        if (text.contains("lymph") || text.contains("node")) {
            String opt = findInText(text, optPatterns);
            if (!opt.isEmpty()) results.put("lymph_result", opt);
        }
        if (text.contains("metastasis") || text.contains("spread") || text.contains("mets")) {
            String opt = findInText(text, optPatterns);
            if (!opt.isEmpty()) results.put("metastasis_result", opt);
        }
        if (text.contains("biopsy") || text.contains("grade") || text.contains("pathology")) {
            String opt = findInText(text, optPatterns);
            if (!opt.isEmpty()) results.put("biopsy_grade", opt);
        }
    }

    private String findInText(String text, String options) {
        Pattern p = Pattern.compile("(?i)(" + options + ")");
        Matcher m = p.matcher(text);
        if (m.find()) return m.group(1).toLowerCase();
        return "";
    }

    private String extractValueFromText(String text, String keyword) {
        // Special case for GFR which often contains '>' sign
        if (keyword.contains("gfr") || keyword.contains("glomerular")) {
            Pattern gfrPattern = Pattern.compile("(?i)(" + keyword + ")[^0-9a-zA-Z]{0,50}(>|<)?\\s*(\\d+)");
            Matcher gfrMatcher = gfrPattern.matcher(text);
            if (gfrMatcher.find()) {
                return gfrMatcher.group(3);
            }
        }

        // Standard numeric extraction with even more flexibility (50 chars)
        Pattern pattern = Pattern.compile("(?i)(" + keyword + ")[^0-9a-zA-Z]{0,50}(\\d+\\.?\\d*)");
        Matcher matcher = pattern.matcher(text);
        if (matcher.find()) {
            return matcher.group(2);
        }
        return "";
    }

    private boolean allPermissionsGranted() {
        for (String permission : REQUIRED_PERMISSIONS) {
            if (ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
        }
        return true;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_CODE_PERMISSIONS) {
            if (allPermissionsGranted()) {
                startCamera();
            } else {
                Toast.makeText(this, "Permissions not granted by the user.", Toast.LENGTH_SHORT).show();
                finish();
            }
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        cameraExecutor.shutdown();
    }
}
