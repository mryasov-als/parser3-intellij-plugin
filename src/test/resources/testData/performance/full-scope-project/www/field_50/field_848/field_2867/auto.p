@field_238[]
$list[^table::sql{
	SELECT
		r.field_2132 AS uid, r.id AS field_2159, r.field_2136 AS dt, r.field_2540 AS field_2541, field_2542 AS field_2543,
		m.field_2205 AS field_698, m.field_2190 AS field_697
	FROM
		field_1785 AS r,
		field_2182 AS m
	WHERE
		r.id = m.field_2159
		AND r.field_2320 = 0
		AND r.field_2542 IS NOT NULL
		AND m.field_2190 > 0
	ORDER BY dt
}]

$field_2868[^table::sql{
	SELECT
		m.field_2159, m.field_2175 AS field_674, p.field_697
	FROM
		field_2182 AS m,
		field_1975.field_1805 AS p
	WHERE
		p.field_674 = m.field_2175
		AND m.field_2159 in (^list.menu{$list.field_2159}[,])
	GROUP BY m.field_2159, m.field_2175
}]

$list[^list.hash(^list.offset[])]

^list.foreach[;v]{
	$v.field_2869[^field_2868.select($field_2868.field_2159 eq $v.field_2159)]
}

$result[$list]
