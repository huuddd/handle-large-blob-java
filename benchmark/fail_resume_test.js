/**
 * Benchmark: Fail & Resume Test
 * 
 * Simulates upload failure and measures resume efficiency.
 * Compares bandwidth wasted between simple upload and multipart upload.
 * 
 * Run with Node.js:
 *   node benchmark/fail_resume_test.js
 */

const http = require('http');
const crypto = require('crypto');
const fs = require('fs');

const CONFIG = {
    serverUrl: process.env.SERVER_URL || 'http://localhost:8081',
    minioUrl: process.env.MINIO_URL || 'http://localhost:9000',
    fileSizeMB: 500, // 500MB file
    partSizeMB: 100, // 100MB parts
    failAtPercent: 80, // Simulate failure at 80%
};

function httpRequest(options, body = null) {
    return new Promise((resolve, reject) => {
        const req = http.request(options, (res) => {
            let data = '';
            res.on('data', chunk => data += chunk);
            res.on('end', () => {
                try {
                    resolve({ 
                        statusCode: res.statusCode, 
                        headers: res.headers,
                        data: data ? JSON.parse(data) : null 
                    });
                } catch {
                    resolve({ statusCode: res.statusCode, headers: res.headers, data });
                }
            });
        });
        req.on('error', reject);
        if (body) req.write(body);
        req.end();
    });
}

async function simulateSimpleUploadFailure() {
    console.log('\n--- Simple Upload (No Resume) ---');
    
    const fileSizeBytes = CONFIG.fileSizeMB * 1024 * 1024;
    const failAtBytes = Math.floor(fileSizeBytes * CONFIG.failAtPercent / 100);
    
    console.log(`File size: ${CONFIG.fileSizeMB}MB`);
    console.log(`Simulated failure at: ${CONFIG.failAtPercent}%`);
    console.log(`Bytes uploaded before failure: ${(failAtBytes / 1024 / 1024).toFixed(2)}MB`);
    console.log(`Bytes wasted: ${(failAtBytes / 1024 / 1024).toFixed(2)}MB`);
    console.log(`To complete: Must re-upload entire ${CONFIG.fileSizeMB}MB`);
    console.log(`Total bandwidth used: ${(fileSizeBytes + failAtBytes) / 1024 / 1024}MB`);
    
    return {
        method: 'simple',
        fileSizeMB: CONFIG.fileSizeMB,
        failAtPercent: CONFIG.failAtPercent,
        bytesWastedMB: failAtBytes / 1024 / 1024,
        totalBandwidthMB: (fileSizeBytes + failAtBytes) / 1024 / 1024
    };
}

async function simulateMultipartUploadFailure() {
    console.log('\n--- Multipart Upload (Resumable) ---');
    
    const fileSizeBytes = CONFIG.fileSizeMB * 1024 * 1024;
    const partSizeBytes = CONFIG.partSizeMB * 1024 * 1024;
    const totalParts = Math.ceil(fileSizeBytes / partSizeBytes);
    const failAtPart = Math.floor(totalParts * CONFIG.failAtPercent / 100);
    const bytesInFailedPart = partSizeBytes * 0.5; // Assume failed halfway through part
    
    console.log(`File size: ${CONFIG.fileSizeMB}MB`);
    console.log(`Part size: ${CONFIG.partSizeMB}MB`);
    console.log(`Total parts: ${totalParts}`);
    console.log(`Simulated failure at part: ${failAtPart} (${CONFIG.failAtPercent}%)`);
    console.log(`Completed parts: ${failAtPart - 1}`);
    console.log(`Bytes wasted (partial part): ${(bytesInFailedPart / 1024 / 1024).toFixed(2)}MB`);
    console.log(`To complete: Upload ${totalParts - failAtPart + 1} remaining parts`);
    
    const remainingBytes = (totalParts - failAtPart + 1) * partSizeBytes;
    const totalBandwidth = fileSizeBytes + bytesInFailedPart;
    
    console.log(`Total bandwidth used: ${(totalBandwidth / 1024 / 1024).toFixed(2)}MB`);
    
    return {
        method: 'multipart',
        fileSizeMB: CONFIG.fileSizeMB,
        partSizeMB: CONFIG.partSizeMB,
        totalParts,
        failAtPart,
        failAtPercent: CONFIG.failAtPercent,
        bytesWastedMB: bytesInFailedPart / 1024 / 1024,
        totalBandwidthMB: totalBandwidth / 1024 / 1024
    };
}

async function testActualResume() {
    console.log('\n--- Actual Resume Test ---');
    
    // Create a smaller test file for actual testing
    const testSizeMB = 10;
    const testPartSizeMB = 2;
    const fileBuffer = crypto.randomBytes(testSizeMB * 1024 * 1024);
    const filename = `resume_test_${Date.now()}.bin`;
    
    console.log(`Creating ${testSizeMB}MB test file with ${testPartSizeMB}MB parts...`);
    
    try {
        // Step 1: Request upload
        const url = new URL(`${CONFIG.serverUrl}/api/v1/uploads/request`);
        const requestBody = JSON.stringify({
            filename,
            sizeBytes: fileBuffer.length,
            contentType: 'application/octet-stream',
            userId: 'benchmark'
        });
        
        const uploadRequest = await httpRequest({
            hostname: url.hostname,
            port: url.port,
            path: url.pathname,
            method: 'POST',
            headers: {
                'Content-Type': 'application/json',
                'Content-Length': Buffer.byteLength(requestBody)
            }
        }, requestBody);
        
        const fileId = uploadRequest.data.fileId;
        console.log(`File ID: ${fileId}`);
        
        // Step 2: Initiate multipart
        const initiateUrl = new URL(`${CONFIG.serverUrl}/api/v1/multipart/${fileId}/initiate`);
        const initiateResponse = await httpRequest({
            hostname: initiateUrl.hostname,
            port: initiateUrl.port,
            path: initiateUrl.pathname,
            method: 'POST'
        });
        
        const parts = initiateResponse.data.parts;
        console.log(`Total parts: ${parts.length}`);
        
        // Step 3: Upload only first half of parts (simulate partial upload)
        const partsToUpload = Math.floor(parts.length / 2);
        console.log(`Uploading ${partsToUpload} parts (simulating partial upload)...`);
        
        for (let i = 0; i < partsToUpload; i++) {
            const part = parts[i];
            const partBuffer = fileBuffer.slice(part.offset, part.offset + part.size);
            
            const partUrl = new URL(part.uploadUrl);
            const partResponse = await httpRequest({
                hostname: partUrl.hostname,
                port: partUrl.port,
                path: partUrl.pathname + partUrl.search,
                method: 'PUT',
                headers: {
                    'Content-Type': 'application/octet-stream',
                    'Content-Length': partBuffer.length
                }
            }, partBuffer);
            
            // Record part completion
            const etag = partResponse.headers.etag || `"part${i}"`;
            const recordUrl = new URL(`${CONFIG.serverUrl}/api/v1/multipart/${fileId}/parts`);
            await httpRequest({
                hostname: recordUrl.hostname,
                port: recordUrl.port,
                path: recordUrl.pathname,
                method: 'POST',
                headers: { 'Content-Type': 'application/json' }
            }, JSON.stringify({ partNumber: part.partNumber, etag }));
        }
        
        // Step 4: Check status (should show missing parts)
        const statusUrl = new URL(`${CONFIG.serverUrl}/api/v1/multipart/${fileId}/status`);
        const statusResponse = await httpRequest({
            hostname: statusUrl.hostname,
            port: statusUrl.port,
            path: statusUrl.pathname,
            method: 'GET'
        });
        
        console.log(`\nUpload status after "failure":`);
        console.log(`  Uploaded parts: ${statusResponse.data.uploadedParts}`);
        console.log(`  Missing parts: ${statusResponse.data.missingParts.length}`);
        console.log(`  Progress: ${statusResponse.data.progressPercent}%`);
        
        // Step 5: Get resume URLs (only for missing parts)
        const resumeUrl = new URL(`${CONFIG.serverUrl}/api/v1/multipart/${fileId}/resume`);
        const resumeResponse = await httpRequest({
            hostname: resumeUrl.hostname,
            port: resumeUrl.port,
            path: resumeUrl.pathname,
            method: 'GET'
        });
        
        console.log(`\nResume info:`);
        console.log(`  Parts to re-upload: ${resumeResponse.data.parts.length}`);
        console.log(`  Bandwidth saved: ${partsToUpload * testPartSizeMB}MB (already uploaded parts)`);
        
        // Step 6: Upload remaining parts
        console.log(`\nUploading remaining ${resumeResponse.data.parts.length} parts...`);
        
        for (const part of resumeResponse.data.parts) {
            const partBuffer = fileBuffer.slice(part.offset, part.offset + part.size);
            
            const partUrl = new URL(part.uploadUrl);
            const partResponse = await httpRequest({
                hostname: partUrl.hostname,
                port: partUrl.port,
                path: partUrl.pathname + partUrl.search,
                method: 'PUT',
                headers: {
                    'Content-Type': 'application/octet-stream',
                    'Content-Length': partBuffer.length
                }
            }, partBuffer);
            
            const etag = partResponse.headers.etag || `"part${part.partNumber}"`;
            const recordUrl = new URL(`${CONFIG.serverUrl}/api/v1/multipart/${fileId}/parts`);
            await httpRequest({
                hostname: recordUrl.hostname,
                port: recordUrl.port,
                path: recordUrl.pathname,
                method: 'POST',
                headers: { 'Content-Type': 'application/json' }
            }, JSON.stringify({ partNumber: part.partNumber, etag }));
        }
        
        // Step 7: Complete upload
        const completeUrl = new URL(`${CONFIG.serverUrl}/api/v1/multipart/${fileId}/complete`);
        const completeResponse = await httpRequest({
            hostname: completeUrl.hostname,
            port: completeUrl.port,
            path: completeUrl.pathname,
            method: 'POST'
        });
        
        console.log(`\nUpload completed: ${completeResponse.data.status}`);
        
        return { success: true, fileId };
        
    } catch (error) {
        console.error('Resume test failed:', error.message);
        return { success: false, error: error.message };
    }
}

async function runBenchmark() {
    console.log('=== Fail & Resume Benchmark ===');
    console.log(`\nConfiguration:`);
    console.log(`  File size: ${CONFIG.fileSizeMB}MB`);
    console.log(`  Part size: ${CONFIG.partSizeMB}MB`);
    console.log(`  Failure point: ${CONFIG.failAtPercent}%`);
    
    const simpleResult = await simulateSimpleUploadFailure();
    const multipartResult = await simulateMultipartUploadFailure();
    
    console.log('\n=== Comparison ===');
    console.log(`\n| Metric | Simple Upload | Multipart Upload |`);
    console.log(`|--------|---------------|------------------|`);
    console.log(`| Bytes wasted | ${simpleResult.bytesWastedMB.toFixed(2)}MB | ${multipartResult.bytesWastedMB.toFixed(2)}MB |`);
    console.log(`| Total bandwidth | ${simpleResult.totalBandwidthMB.toFixed(2)}MB | ${multipartResult.totalBandwidthMB.toFixed(2)}MB |`);
    console.log(`| Bandwidth saved | - | ${(simpleResult.totalBandwidthMB - multipartResult.totalBandwidthMB).toFixed(2)}MB |`);
    
    // Run actual resume test if server is available
    console.log('\n--- Running actual resume test ---');
    const actualResult = await testActualResume();
    
    const results = {
        config: CONFIG,
        simpleUpload: simpleResult,
        multipartUpload: multipartResult,
        actualTest: actualResult
    };
    
    fs.mkdirSync('benchmark/results', { recursive: true });
    fs.writeFileSync('benchmark/results/fail_resume.json', JSON.stringify(results, null, 2));
    console.log('\nResults saved to benchmark/results/fail_resume.json');
}

runBenchmark().catch(console.error);
