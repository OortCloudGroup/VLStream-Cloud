"""Writes and reads one object through the S3 API of a freshly started storage server.

Usage: storage-s3-check.py ENDPOINT ACCESS_KEY SECRET_KEY BUCKET
Every object and the bucket itself are removed again, so the check leaves the
server in its initial state.
"""

import sys

import boto3
from botocore.config import Config

endpoint, access_key, secret_key, bucket = sys.argv[1:5]
client = boto3.client(
    "s3",
    endpoint_url=endpoint,
    aws_access_key_id=access_key,
    aws_secret_access_key=secret_key,
    region_name="us-east-1",
    config=Config(signature_version="s3v4", s3={"addressing_style": "path"}, retries={"max_attempts": 2}),
)
key = "vlstream-storage-check/probe.txt"
body = b"vlstream bundled storage check"
try:
    client.create_bucket(Bucket=bucket)
    client.put_object(Bucket=bucket, Key=key, Body=body)
    read_back = client.get_object(Bucket=bucket, Key=key)["Body"].read()
    if read_back != body:
        raise SystemExit(f"object read back as {read_back!r}, expected {body!r}")
    listed = client.list_objects_v2(Bucket=bucket, Prefix=key).get("Contents", [])
    if [item["Key"] for item in listed] != [key]:
        raise SystemExit(f"listed keys {listed!r}, expected only {key}")
    print(f"S3 write and read succeeded on {endpoint} in bucket {bucket}")
finally:
    client.delete_object(Bucket=bucket, Key=key)
    client.delete_bucket(Bucket=bucket)
