"""Generate the acceptor for the pinned BTstack revision without modifying its tree."""
from pathlib import Path
src = Path("btstack/src/classic/avdtp_acceptor.c").read_text()

def edit(match, replacement):
    global src
    if src.count(match) != 1:
        raise RuntimeError("Unsupported AVDTP acceptor revision: " + match)
    src = src.replace(match, replacement)

# Each phone should see exactly one SEP per codec, including when both select AAC.
# Reject cached SEIDs from another signaling session before changing SEP state.
edit('#include "l2cap.h"', '#include "l2cap.h"\nextern bool zx_owns_sep(uint16_t cid, uint8_t seid);')
edit('if (!stream_endpoint){\n        connection->acceptor_connection_state = acceptor_connection_state;',
     'if (!stream_endpoint || !zx_owns_sep(connection->avdtp_cid, connection->acceptor_local_seid)){\n'
     '        connection->acceptor_connection_state = acceptor_connection_state;')
edit('    uint8_t command[2+2*AVDTP_MAX_NUM_SEPS];',
     '    avdtp_connection_t *owner = avdtp_get_connection_for_l2cap_signaling_cid(cid);\n'
     '    if (!owner) return -1;\n    uint8_t command[2+2*AVDTP_MAX_NUM_SEPS];')
edit('        command[pos++] = (stream_endpoint->sep.seid << 2)',
     '        if (!zx_owns_sep(owner->avdtp_cid, stream_endpoint->sep.seid)) continue;\n'
     '        command[pos++] = (stream_endpoint->sep.seid << 2)')
Path("zx_acceptor.c").write_text(src)
