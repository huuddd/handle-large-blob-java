/**
 * Benchmark: Naive Upload vs Direct Upload
 * 
 * Compares server proxy upload (naive) with presigned URL upload (direct).
 * 
 * Run with k6:
 *   k6 run benchmark/naive_vs_direct.js
 * 
 * Or with Node.js:
 *   node benchmark/naive_vs_direct.js
 */

const http = require('http');
const https = require('https');
const fs = require('fs');
const crypto = require('crypto');

const CONFIG = {
    serverUrl: process.env.SERVER_URL || 'http://localhost:8081',
    minioUrl: process.env.MINIO_URL || 'http://localhost:9000',
    fileSizes: [1, 10, 50, 100], // MB
    iterations: 3,
};

async function generateTestFile(sizeMB) {
    const buffer = crypto.randomBytes(sizeMB * 1024 * 1024);
    return buffer;
}

async function uploadNaive(fileBuffer, filename) {
    return new Promise((resolve, reject) => {
        const boundary = '----FormBoundary' + crypto.randomBytes(16).toString('hex');
        
        const header = `--${boundary}\r\nContent-Disposition: form-data; name="file"; filename="${filename}"\r\nContent-Type: application/octet-stream\r\n\r\n`;
        const footer = `\r\n--${boundary}--\r\n`;
        
        const body = Buffer.concat([
            Buffer.from(header),
            fileBuffer,
            Buffer.from(footer)
        ]);

        const url = new URL(`${CONFIG.serverUrl}/api/v1/naive/upload`);
        const options = {
            hostname: url.hostname,
            port: url.port,
            path: url.pathname,
            method: 'POST',
            headers: {
                'Content-Type': `multipart/form-data; boundary=${boundary}`,
                'Content-Length': body.length
            }
        };

        const startTime = Date.now();
        const req = http.request(options, (res) => {
            let data = '';
            res.on('data', chunk => data += chunk);
            res.on('end', () => {
                const duration = Date.now() - startTime;
                resolve({
                    success: res.statusCode === 200,
                    duration,
                    statusCode: res.statusCode,
                    response: data
                });
            });
        });

        req.on('error', reject);
        req.write(body);
        req.end();
    });
}

async function uploadDirect(fileBuffer, filename) {
    // Step 1: Request upload URL
    const requestStart = Date.now();
    
    const requestUploadResponse = await new Promise((resolve, reject) => {
        const url = new URL(`${CONFIG.serverUrl}/api/v1/uploads/request`);
        const body = JSON.stringify({
            filename,
            sizeBytes: fileBuffer.length,
            contentType: 'application/octet-stream',
            userId: 'benchmark'
        });

        const options = {
            hostname: url.hostname,
            port: url.port,
            path: url.pathname,
            method: 'POST',
            headers: {
                'Content-Type': 'application/json',
                'Content-Length': Buffer.byteLength(body)
            }
        };

        const req = http.request(options, (res) => {
            let data = '';
            res.on('data', chunk => data += chunk);
            res.on('end', () => resolve(JSON.parse(data)));
        });

        req.on('error', reject);
        req.write(body);
        req.end();
    });

    if (!requestUploadResponse.uploadUrl) {
        return { success: false, error: 'No upload URL received' };
    }

    // Step 2: Upload directly to MinIO
    const uploadResponse = await new Promise((resolve, reject) => {
        const url = new URL(requestUploadResponse.uploadUrl);
        const options = {
            hostname: url.hostname,
            port: url.port,
            path: url.pathname + url.search,
            method: 'PUT',
            headers: {
                'Content-Type': 'application/octet-stream',
                'Content-Length': fileBuffer.length
            }
        };

        const req = http.request(options, (res) => {
            let data = '';
            res.on('data', chunk => data += chunk);
            res.on('end', () => resolve({ statusCode: res.statusCode }));
        });

        req.on('error', reject);
        req.write(fileBuffer);
        req.end();
    });

    // Step 3: Complete upload
    await new Promise((resolve, reject) => {
        const url = new URL(`${CONFIG.serverUrl}/api/v1/uploads/${requestUploadResponse.fileId}/complete`);
        const options = {
            hostname: url.hostname,
            port: url.port,
            path: url.pathname,
            method: 'POST'
        };

        const req = http.request(options, (res) => {
            let data = '';
            res.on('data', chunk => data += chunk);
            res.on('end', () => resolve(JSON.parse(data)));
        });

        req.on('error', reject);
        req.end();
    });

    const duration = Date.now() - requestStart;
    return {
        success: uploadResponse.statusCode === 200,
        duration,
        fileId: requestUploadResponse.fileId
    };
}

async function runBenchmark() {
    console.log('=== Naive vs Direct Upload Benchmark ===\n');
    console.log(`Server: ${CONFIG.serverUrl}`);
    console.log(`MinIO: ${CONFIG.minioUrl}`);
    console.log(`Iterations per size: ${CONFIG.iterations}\n`);

    const results = [];

    for (const sizeMB of CONFIG.fileSizes) {
        console.log(`\n--- Testing ${sizeMB}MB file ---`);
        
        const fileBuffer = await generateTestFile(sizeMB);
        const filename = `test_${sizeMB}mb_${Date.now()}.bin`;

        // Naive upload
        const naiveResults = [];
        for (let i = 0; i < CONFIG.iterations; i++) {
            try {
                const result = await uploadNaive(fileBuffer, filename);
                naiveResults.push(result.duration);
                console.log(`  Naive #${i + 1}: ${result.duration}ms`);
            } catch (e) {
                console.log(`  Naive #${i + 1}: FAILED - ${e.message}`);
            }
        }

        // Direct upload
        const directResults = [];
        for (let i = 0; i < CONFIG.iterations; i++) {
            try {
                const result = await uploadDirect(fileBuffer, filename);
                directResults.push(result.duration);
                console.log(`  Direct #${i + 1}: ${result.duration}ms`);
            } catch (e) {
                console.log(`  Direct #${i + 1}: FAILED - ${e.message}`);
            }
        }

        const naiveAvg = naiveResults.length > 0 
            ? naiveResults.reduce((a, b) => a + b, 0) / naiveResults.length 
            : 0;
        const directAvg = directResults.length > 0 
            ? directResults.reduce((a, b) => a + b, 0) / directResults.length 
            : 0;

        results.push({
            sizeMB,
            naiveAvgMs: Math.round(naiveAvg),
            directAvgMs: Math.round(directAvg),
            improvement: naiveAvg > 0 ? Math.round((1 - directAvg / naiveAvg) * 100) : 0
        });
    }

    console.log('\n=== Results Summary ===\n');
    console.log('| Size (MB) | Naive (ms) | Direct (ms) | Improvement |');
    console.log('|-----------|------------|-------------|-------------|');
    for (const r of results) {
        console.log(`| ${r.sizeMB.toString().padStart(9)} | ${r.naiveAvgMs.toString().padStart(10)} | ${r.directAvgMs.toString().padStart(11)} | ${r.improvement.toString().padStart(10)}% |`);
    }

    // Save results
    fs.mkdirSync('benchmark/results', { recursive: true });
    fs.writeFileSync('benchmark/results/naive_vs_direct.json', JSON.stringify(results, null, 2));
    console.log('\nResults saved to benchmark/results/naive_vs_direct.json');
}

runBenchmark().catch(console.error);
