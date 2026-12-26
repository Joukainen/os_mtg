# Read by every bash in server-setup.yml through BASH_ENV. Shows which command failed next to the result of the run.
set -E
trap 'echo "::error::line $LINENO: $BASH_COMMAND"' ERR
