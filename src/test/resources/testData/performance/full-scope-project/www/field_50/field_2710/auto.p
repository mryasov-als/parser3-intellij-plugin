@field_238[]
$field_2710[^table::sql{
	select
		s.field_2714, s.field_2715, s.field_697, s.field_1879, s.field_698,
		p.field_697 AS field_2857
	from
		field_2709 AS s
		LEFT JOIN field_1975.field_1805 AS p ON p.field_674 = s.field_2715
	where
		s.field_697 > 0
}]

$TestType_1854[^TestType_1854::create[]]
# Тестовый комментарий
# Тестовый комментарий


$all[^table::sql{
	SELECT
		b.field_674, t.field_2714, r.field_2136,
		p.field_697
	FROM
		field_2698 AS b,
		field_2724 AS t,
		field_1785 AS r,
		field_1975.field_1805 AS p
	WHERE
		t.field_2714 in (select field_2714 from field_2709 where field_697 > 0)
# Тестовый комментарий
		AND b.field_674 is not null
		AND t.field_2693 = b.id
		AND r.field_2208 = t.field_2714
		AND p.field_674 = b.field_674
	GROUP BY t.field_2714, b.field_674
}]

$field_87[^hash::create[]]
^field_2710.menu{
	$list[^all.select($all.field_2714 == $field_2710.field_2714)]
	$field_87.[$field_2710.field_2714][
		$.dt[$list.field_2136]
		$.field_697($field_2710.field_697)
		$.field_1879($field_2710.field_1879)
		$.field_698($field_2710.field_698)
		$.list[^hash::create[]]
	]
	$field_2844[$field_87.[$field_2710.field_2714]]
	^list.menu{
		$field_2844.list.[$list.field_697][
			$.field_674[$list.field_674]
			$.field_697[$list.field_697]
			$.field_2858($list.field_674 eq $field_2710.field_2715)
		]
	}
}

$result[$field_87]

# Тестовый комментарий
