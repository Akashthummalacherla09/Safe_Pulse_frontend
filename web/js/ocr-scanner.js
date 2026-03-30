/**
 * SafePulse Web OCR Scanner
 * Uses Tesseract.js for client-side OCR and regex mapping for health metrics.
 */

const SafePulseOCR = {
    // Mapping patterns (same as Android)
    mappings: {
        systolic: /systolic|bp|blood pressure|high bp|systol|b\.p|sys/i,
        diastolic: /diastolic|low bp|diastol|dia/i,
        cholesterol: /cholesterol|total chol|tc|chol|lipid/i,
        ldl: /ldl|low density|ldl-c|bad chol/i,
        sugar: /sugar|glucose|diabetes|fbs|ppbs|hba1c|hb1ac|fbg|fasting|post prandial|ppbg/i,
        creatinine: /creatinine|cr|serum cr|creat|crea/i,
        urea: /urea|bun|blood urea|nitrogen/i,
        gfr: /gfr|egfr|glomerular|filtration|filtrat/i,
        alt: /alt|sgpt|gpt|alanin/i,
        ast: /ast|sgot|got|aspartat/i,
        bilirubin: /bilirubin|bili|total bili|t\.bili|bil/i,
        albumin: /albumin|alb|serum alb/i,
        alp: /alp|alkaline|alk\.phos/i,
        fev1: /fev1|forced expiratory/i,
        fvc: /fvc|vital capacity/i,
        ratio: /ratio|fev1\/fvc|f\.ratio|treadmill/i,
        spo2: /spo2|oxygen|saturation|o2|sat/i,
        tumor_size: /tumor size|diameter|lesion|mass|size/i,
        score: /score|mmse|moca|cognitive|total score|points/i,
        age: /age|yr|years old/i
    },

    options: {
        ecg_result: /ecg|ekg/i,
        protein_result: /protein|albuminuria|urine p|prot|alb/i,
        smoking_result: /smoking|tobacco|smoker/i,
        lymph_result: /lymph node|nodes/i,
        metastasis_result: /metastasis|spread|mets/i,
        clinical_result: /clinical|assessment|result/i,
        biopsy_grade: /biopsy|grade|pathology/i
    },

    optValues: "normal|abnormal|absent|present|positive|negative|yes|no|low|intermediate|high|grade i|grade ii|grade iii|trace|nil|none|neg|moderate",

    /**
     * Scan image and return a map of extracted data
     * @param {File|string} imageSource 
     * @returns {Promise<Object>}
     */
    async scanImage(imageSource) {
        if (typeof Tesseract === 'undefined') {
            throw new Error("Tesseract.js not loaded. Please include the script.");
        }

        const worker = await Tesseract.createWorker();
        await worker.loadLanguage('eng');
        await worker.initialize('eng');
        const { data: { text } } = await worker.recognize(imageSource);
        await worker.terminate();

        return this.parseText(text);
    },

    parseText(text) {
        // Fix common OCR errors globally
        text = text.replace(/(\d)[oO]/g, '$10')
                  .replace(/[oO](\d)/g, '0$1')
                  .replace(/(\d)[ilI]/g, '$11')
                  .replace(/[ilI](\d)/g, '1$1');
                  
        const results = {};
        const lines = text.split('\n').map(l => l.trim().toLowerCase());
        const fullText = text.toLowerCase();

        // 1. Line-by-line analysis with 3-line sliding window
        for (let i = 0; i < lines.length; i++) {
            const currentLine = lines[i];
            const next1 = (i + 1 < lines.length) ? lines[i+1] : "";
            const next2 = (i + 2 < lines.length) ? lines[i+2] : "";
            const context = currentLine + " " + next1 + " " + next2;

            // Robust BP Check
            const bpMatch = context.match(/(\d{2,3})\s*[\/\-]\s*(\d{2,3})/);
            if (bpMatch && !results.systolic) {
                results.systolic = bpMatch[1];
                results.diastolic = bpMatch[2];
            }

            // Numeric extraction
            for (const [key, regex] of Object.entries(this.mappings)) {
                if (results[key]) continue;
                const val = this.extractValue(context, regex);
                if (val) results[key] = val;
            }

            // Options extraction
            for (const [key, regex] of Object.entries(this.options)) {
                if (results[key]) continue;
                if (regex.test(context)) {
                    const opt = this.findOption(context);
                    if (opt) results[key] = this.normalizeOption(key, opt);
                }
            }
        }

        // 2. Global fallback for anything missed
        for (const [key, regex] of Object.entries(this.mappings)) {
            if (!results[key]) {
                const val = this.extractValue(fullText, regex);
                if (val) results[key] = val;
            }
        }

        return results;
    },

    extractValue(text, keywordRegex) {
        // Handle GFR specially for '>' or '<'
        if (keywordRegex.toString().includes("gfr")) {
            const gfrMatch = text.match(new RegExp(`(${keywordRegex.source})[^0-9a-z]{0,60}([><])?\\s*(\\d+)`, 'i'));
            if (gfrMatch) return gfrMatch[3];
        }

        // Allow up to 60 chars of junk between keyword and value
        const match = text.match(new RegExp(`(${keywordRegex.source})[^0-9a-z]{0,60}(\\d+\\.?\\d*)`, 'i'));
        return match ? match[2] : null;
    },

    findOption(text) {
        const match = text.match(new RegExp(`(${this.optValues})`, 'i'));
        return match ? match[1].toLowerCase() : null;
    },

    normalizeOption(key, opt) {
        if (key === 'protein_result') {
            if (opt.match(/high|\+|present|positive|trace/i)) return 'present';
            if (opt.match(/low|\-|absent|negative|nil|none|neg/i)) return 'absent';
        }
        if (key === 'clinical_result') {
            if (opt.match(/moderate/i)) return 'mci';
            if (opt.match(/normal/i)) return 'normal';
        }
        if (key === 'ecg_result') {
            if (opt.match(/normal/i)) return 'normal';
            if (opt.match(/abnormal/i)) return 'abnormal';
        }
        if (key === 'smoking_result') {
            if (opt.match(/yes|positive|smoker|high/i)) return 'yes';
            if (opt.match(/no|negative|absent|low/i)) return 'no';
        }
        return opt;
    }
};

// UI Bridge helper
function initWebScanner(callback) {
    const input = document.createElement('input');
    input.type = 'file';
    input.accept = 'image/*';
    input.style.display = 'none';
    
    input.onchange = async (e) => {
        const file = e.target.files[0];
        if (!file) return;

        // Show UI loading
        const loader = document.createElement('div');
        loader.id = 'ocr-loader';
        loader.innerHTML = `
            <div style="position:fixed; top:0; left:0; width:100%; height:100%; background:rgba(0,0,0,0.8); z-index:9999; display:flex; flex-direction:column; align-items:center; justify-content:center; color:white;">
                <div class="spinner" style="width:50px; height:50px; border:5px solid #fff; border-top:5px solid #0EA5E9; border-radius:50%; animation:spin 1s linear infinite; margin-bottom:1rem;"></div>
                <p style="font-weight:900; letter-spacing:1px;">AI ANALYZING REPORT...</p>
                <p style="font-size:0.8rem; opacity:0.7;">This may take a few seconds</p>
            </div>
            <style>@keyframes spin { 0% { transform: rotate(0deg); } 100% { transform: rotate(360deg); } }</style>
        `;
        document.body.appendChild(loader);

        try {
            const results = await SafePulseOCR.scanImage(file);
            document.body.removeChild(loader);
            if (Object.keys(results).length === 0) {
                alert("No health data found in the image. Please ensure the text is clear.");
            } else {
                callback(results);
            }
        } catch (err) {
            console.error(err);
            document.body.removeChild(loader);
            alert("Error processing report: " + err.message);
        }
    };
    
    document.body.appendChild(input);
    input.click();
}
