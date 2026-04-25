#!/bin/bash

echo "=== Seeding test data ==="

# Wait for services to be ready
echo "Waiting for services..."
sleep 5

# Create test files of various sizes
echo "Creating test files..."
dd if=/dev/urandom of=/tmp/test_1mb.bin bs=1M count=1 2>/dev/null
dd if=/dev/urandom of=/tmp/test_10mb.bin bs=1M count=10 2>/dev/null
dd if=/dev/urandom of=/tmp/test_100mb.bin bs=1M count=100 2>/dev/null

echo "Test files created:"
ls -lh /tmp/test_*.bin

echo "=== Seed complete ==="
