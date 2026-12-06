#!/usr/bin/env bash
DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
echo "Starting CouchDeck Laptop Web Remote on http://127.0.0.1:8765 ..."
python3 "$DIR/fire_remote_server.py" "$@"
