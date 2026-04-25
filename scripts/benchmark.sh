#!/bin/bash

echo "=== Running Benchmarks ==="

# Check if k6 is installed
if ! command -v k6 &> /dev/null; then
    echo "k6 not found. Installing via npm..."
    npm install -g k6 || echo "Please install k6 manually: https://k6.io/docs/getting-started/installation/"
fi

# Run benchmarks
echo "Running naive vs direct benchmark..."
k6 run benchmark/naive_vs_direct.js --out json=benchmark/results/naive_vs_direct.json 2>/dev/null || \
    node benchmark/naive_vs_direct.js

echo "Running fail resume test..."
k6 run benchmark/fail_resume_test.js --out json=benchmark/results/fail_resume.json 2>/dev/null || \
    node benchmark/fail_resume_test.js

echo "Running parallel download test..."
k6 run benchmark/parallel_download.js --out json=benchmark/results/parallel_download.json 2>/dev/null || \
    node benchmark/parallel_download.js

echo "=== Benchmark complete ==="
